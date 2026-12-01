/*
 * Phase 7/8 gate: the durable processing engine + real pipeline, against real PostgreSQL, with the AI service
 * replaced by a scripted Mockito mock (so failures can be injected precisely).
 *
 * Covers: happy path with chunk storage and indexing; permanent vs transient failures; backoff; attempt limits;
 * crash/restart recovery through lease expiry; concurrent claims (SKIP LOCKED); duplicate-job prevention;
 * deletion while processing; re-indexing idempotency; manual retry; monitoring; durable vector cleanup.
 */
package dev.nexus.processing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.nexus.knowledge.application.AiServiceClient;
import dev.nexus.knowledge.application.AiServiceException;
import dev.nexus.knowledge.application.VectorJanitor;
import dev.nexus.knowledge.domain.DocumentChunk;
import dev.nexus.processing.application.ProcessingWorker;
import io.micrometer.core.instrument.MeterRegistry;
import dev.nexus.processing.persistence.JobQueue;
import dev.nexus.support.IntegrationTest;
import dev.nexus.support.TestApi;
import dev.nexus.support.TestApi.Session;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class ProcessingIT extends IntegrationTest {

    @MockitoBean
    AiServiceClient ai;

    @Autowired
    ProcessingWorker worker;

    @Autowired
    MeterRegistry meters;

    @Autowired
    JobQueue queue;

    @Autowired
    VectorJanitor janitor;

    @Autowired
    JdbcTemplate jdbc;

    private Session user;
    private String projectId;
    private String workspaceId;

    @BeforeEach
    void setUp() {
        // Jobs left queued by other test classes (shared database) must not be picked up here.
        jdbc.update("update processing_jobs set state = 'SUCCEEDED', locked_by = null, locked_until = null "
                + "where state in ('QUEUED', 'RUNNING')");
        reset(ai);
        scriptHappyAi();
        user = api().newUser();
        workspaceId = api().post("/api/v1/workspaces", Map.of("name", "Proc"), user.token()).json().get("id").asString();
        projectId = api().post("/api/v1/workspaces/" + workspaceId + "/projects", Map.of("name", "P"), user.token())
                .json().get("id").asString();
    }

    /** doReturn/doAnswer style: safe to call even when a method is currently stubbed to throw. */
    private void scriptHappyAi() {
        org.mockito.Mockito.doReturn(new AiServiceClient.Extraction("TXT", 2, 40,
                List.of(new AiServiceClient.Segment("First page text.", 1, null),
                        new AiServiceClient.Segment("Second page text.", 2, "Results"))))
                .when(ai).extract(any(), anyString(), anyString());
        org.mockito.Mockito.doReturn(new AiServiceClient.Chunking(1200, 200, List.of(
                new AiServiceClient.Chunk(0, "First page text.", 1, null, 0, 0, 16),
                new AiServiceClient.Chunk(1, "Second page text.", 2, "Results", 1, 0, 17))))
                .when(ai).chunk(anyList());
        org.mockito.Mockito.doAnswer(inv -> {
            List<String> texts = inv.getArgument(0);
            List<List<Float>> vectors = new ArrayList<>();
            texts.forEach(t -> vectors.add(Collections.nCopies(384, 0.1f)));
            return new AiServiceClient.Embeddings("test-model", 384, vectors);
        }).when(ai).embedDocuments(anyList());
    }

    private String upload(String name, String content) {
        TestApi.Response res = api().upload("/api/v1/projects/" + projectId + "/documents", name, content.getBytes(),
                "text/plain", user.token());
        assertThat(res.status()).isEqualTo(201);
        return res.json().get("id").asString();
    }

    private String status(String docId) {
        return api().get("/api/v1/documents/" + docId, user.token()).json().get("status").asString();
    }

    private Map<String, Object> job(String docId) {
        return jdbc.queryForMap("select * from processing_jobs where document_id = ? order by created_at desc limit 1",
                UUID.fromString(docId));
    }

    private void makeDue(String docId) {
        jdbc.update("update processing_jobs set run_after = now() - interval '1 second' where document_id = ? and state = 'QUEUED'",
                UUID.fromString(docId));
    }

    private double runs(String outcome) {
        return meters.get("nexus.processing.job.duration").tag("outcome", outcome).timer().count();
    }

    @Test
    void queueStatsCountDueJobsAndTheAgeOfTheOldestOne() {
        upload("due.txt", "x");
        String later = upload("later.txt", "y");
        jdbc.update("update processing_jobs set run_after = now() + interval '1 hour' where document_id = ?",
                UUID.fromString(later));
        Instant inTenSeconds = Instant.now().plusSeconds(10);

        JobQueue.QueueStats stats = queue.stats(inTenSeconds);

        assertThat(stats.queued()).isEqualTo(2);          // both are queued...
        assertThat(stats.due()).isEqualTo(1);             // ...but only one is claimable now
        assertThat(stats.running()).isZero();
        assertThat(stats.oldestDueAgeSeconds()).isBetween(9.0, 15.0);
    }

    @Test
    void finishedRunsAreRecordedPerOutcome() {
        double succeededBefore = runs("succeeded");
        double retriedBefore = runs("retried");
        upload("ok.txt", "fine");
        worker.runOnce();
        assertThat(runs("succeeded")).isEqualTo(succeededBefore + 1);

        doThrow(new AiServiceException("AI service unreachable", "UNREACHABLE", false, null)).when(ai).chunk(anyList());
        upload("flaky.txt", "flaky");
        worker.runOnce();
        assertThat(runs("retried")).isEqualTo(retriedBefore + 1);
        // Gauges are registered for every state, so dashboards and alerts see 0 rather than "no data".
        assertThat(meters.get("nexus.processing.queue.jobs").tag("state", "due").gauge()).isNotNull();
        assertThat(meters.get("nexus.processing.workers.capacity").gauge().value()).isPositive();
    }

    @Test
    void uploadEnqueuesAJobInTheSameTransactionAndTheWorkerCompletesIt() {
        String doc = upload("a.txt", "hello world");
        assertThat(status(doc)).isEqualTo("QUEUED");
        assertThat(job(doc).get("state")).isEqualTo("QUEUED");

        assertThat(worker.runOnce()).isTrue();

        TestApi.Response res = api().get("/api/v1/documents/" + doc, user.token());
        assertThat(res.json().get("status").asString()).isEqualTo("COMPLETED");
        assertThat(res.json().get("chunkCount").asInt()).isEqualTo(2);
        assertThat(res.json().get("pageCount").asInt()).isEqualTo(2);
        Map<String, Object> job = job(doc);
        assertThat(job.get("state")).isEqualTo("SUCCEEDED");
        assertThat(job.get("attempts")).isEqualTo(1);
        assertThat(job.get("finished_at")).isNotNull();

        // Chunks stored with deterministic ids; the same ids were sent to the vector index with the right scope.
        List<UUID> chunkIds = jdbc.queryForList("select id from document_chunks where document_id = ? order by chunk_index",
                UUID.class, UUID.fromString(doc));
        assertThat(chunkIds).containsExactly(DocumentChunk.idFor(UUID.fromString(doc), 0), DocumentChunk.idFor(UUID.fromString(doc), 1));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AiServiceClient.VectorPoint>> points = ArgumentCaptor.forClass(List.class);
        verify(ai).indexDocument(eq(UUID.fromString(doc)), eq(UUID.fromString(workspaceId)), eq(UUID.fromString(projectId)), points.capture());
        assertThat(points.getValue()).extracting(AiServiceClient.VectorPoint::chunkId).containsExactlyElementsOf(chunkIds);

        TestApi.Response jobs = api().get("/api/v1/documents/" + doc + "/jobs", user.token());
        assertThat(jobs.json().get(0).get("durationMs").isNumber()).isTrue();
    }

    @Test
    void permanentFailureFailsImmediatelyAndManualRetryRecovers() {
        when(ai.extract(any(), anyString(), anyString()))
                .thenThrow(new AiServiceException("No extractable text was found", "NO_TEXT", true, null));
        String doc = upload("scan.txt", "content");

        worker.runOnce();

        TestApi.Response res = api().get("/api/v1/documents/" + doc, user.token());
        assertThat(res.json().get("status").asString()).isEqualTo("FAILED");
        assertThat(res.json().get("errorMessage").asString()).contains("No extractable text");
        assertThat(job(doc).get("state")).isEqualTo("FAILED");
        assertThat(job(doc).get("attempts")).isEqualTo(1);   // permanent: no automatic retries

        scriptHappyAi();
        TestApi.Response retry = api().post("/api/v1/documents/" + doc + "/retry", null, user.token());
        assertThat(retry.status()).isEqualTo(202);
        assertThat(retry.json().get("status").asString()).isEqualTo("QUEUED");
        worker.runOnce();
        assertThat(status(doc)).isEqualTo("COMPLETED");
        assertThat(api().get("/api/v1/documents/" + doc + "/jobs", user.token()).json().size()).isEqualTo(2);
    }

    @Test
    void transientFailureIsRetriedWithBackoffThenSucceeds() {
        when(ai.extract(any(), anyString(), anyString()))
                .thenThrow(new AiServiceException("AI service unreachable", "UNREACHABLE", false, null))
                .thenCallRealMethod();
        scriptHappyAiAfterFirstFailure();
        String doc = upload("b.txt", "content b");

        worker.runOnce();
        assertThat(status(doc)).isEqualTo("QUEUED");
        Map<String, Object> job = job(doc);
        assertThat(job.get("state")).isEqualTo("QUEUED");
        assertThat(job.get("attempts")).isEqualTo(1);
        assertThat((String) job.get("last_error")).contains("unreachable");
        assertThat(((java.sql.Timestamp) job.get("run_after")).toInstant()).isAfter(Instant.now().plusSeconds(5));

        assertThat(worker.runOnce()).isFalse();   // backoff: not due yet
        makeDue(doc);
        worker.runOnce();
        assertThat(status(doc)).isEqualTo("COMPLETED");
        assertThat(job(doc).get("attempts")).isEqualTo(2);
    }

    private void scriptHappyAiAfterFirstFailure() {
        // thenCallRealMethod would hit the network; instead re-script: first call fails, later calls succeed.
        reset(ai);
        scriptHappyAi();
        when(ai.extract(any(), anyString(), anyString()))
                .thenThrow(new AiServiceException("AI service unreachable", "UNREACHABLE", false, null))
                .thenReturn(new AiServiceClient.Extraction("TXT", null, 10,
                        List.of(new AiServiceClient.Segment("Recovered text.", null, null))));
    }

    @Test
    void transientFailuresStopAfterMaxAttempts() {
        when(ai.extract(any(), anyString(), anyString()))
                .thenThrow(new AiServiceException("AI service unreachable", "UNREACHABLE", false, null));
        String doc = upload("c.txt", "content c");

        for (int i = 0; i < 3; i++) {
            makeDue(doc);
            worker.runOnce();
        }
        assertThat(status(doc)).isEqualTo("FAILED");
        assertThat(job(doc).get("state")).isEqualTo("FAILED");
        assertThat(job(doc).get("attempts")).isEqualTo(3);
        makeDue(doc);
        assertThat(worker.runOnce()).isFalse();
    }

    @Test
    void jobOfACrashedWorkerIsRecoveredAfterItsLeaseExpires() {
        String doc = upload("d.txt", "content d");
        // Simulate a worker that claimed the job, reached EXTRACTING, and then died (its lease is already expired).
        Optional<JobQueue.ClaimedJob> claimed = queue.claim("dead-worker", Instant.now(), Duration.ofSeconds(-1));
        assertThat(claimed).isPresent();
        jdbc.update("update documents set status = 'EXTRACTING' where id = ?", UUID.fromString(doc));

        worker.runOnce();   // recovery sweep re-queues it, then this worker claims and completes it

        assertThat(status(doc)).isEqualTo("COMPLETED");
        Map<String, Object> job = job(doc);
        assertThat(job.get("attempts")).isEqualTo(2);
        assertThat((String) job.get("last_error")).contains("lease expired");
    }

    @Test
    void crashOnTheLastAttemptFailsTheDocumentInsteadOfLoopingForever() {
        String doc = upload("e.txt", "content e");
        jdbc.update("update processing_jobs set attempts = 2 where document_id = ?", UUID.fromString(doc));
        queue.claim("dead-worker", Instant.now(), Duration.ofSeconds(-1));   // attempt 3 of 3, then "crash"

        worker.recover();

        assertThat(status(doc)).isEqualTo("FAILED");
        assertThat(job(doc).get("state")).isEqualTo("FAILED");
    }

    @Test
    void concurrentWorkersNeverClaimTheSameJob() throws Exception {
        upload("f1.txt", "one");
        upload("f2.txt", "two");
        int workers = 6;
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Optional<JobQueue.ClaimedJob>>> results = new ArrayList<>();
        for (int i = 0; i < workers; i++) {
            String id = "w" + i;
            results.add(pool.submit(() -> {
                start.await();
                return queue.claim(id, Instant.now(), Duration.ofMinutes(5));
            }));
        }
        start.countDown();
        List<UUID> claimedJobs = new ArrayList<>();
        for (Future<Optional<JobQueue.ClaimedJob>> f : results) {
            f.get().ifPresent(j -> claimedJobs.add(j.jobId()));
        }
        pool.shutdown();
        assertThat(claimedJobs).hasSize(2).doesNotHaveDuplicates();
    }

    @Test
    void aDocumentCanHaveOnlyOneActiveJob() {
        String doc = upload("g.txt", "content g");
        assertThatThrownBy(() -> queue.enqueue(UUID.randomUUID(), UUID.fromString(doc), "PROCESS", 3, Instant.now()))
                .isInstanceOf(DuplicateKeyException.class);
        assertThat(api().post("/api/v1/documents/" + doc + "/retry", null, user.token()).status()).isEqualTo(409);
    }

    @Test
    void deletingADocumentWhileItIsProcessedStopsTheJobCleanly() {
        String doc = upload("h.txt", "content h");
        when(ai.extract(any(), anyString(), anyString())).thenAnswer(inv -> {
            jdbc.update("delete from documents where id = ?", UUID.fromString(doc));   // user deletes mid-extraction
            return new AiServiceClient.Extraction("TXT", null, 5, List.of(new AiServiceClient.Segment("text", null, null)));
        });

        worker.runOnce();

        assertThat(jdbc.queryForObject("select count(*) from document_chunks where document_id = ?", Integer.class,
                UUID.fromString(doc))).isZero();
        assertThat(jdbc.queryForObject("select count(*) from processing_jobs where document_id = ?", Integer.class,
                UUID.fromString(doc))).isZero();
    }

    @Test
    void reindexIsIdempotent() {
        String doc = upload("i.txt", "content i");
        worker.runOnce();
        List<UUID> before = jdbc.queryForList("select id from document_chunks where document_id = ? order by chunk_index",
                UUID.class, UUID.fromString(doc));

        assertThat(api().post("/api/v1/documents/" + doc + "/reindex", null, user.token()).status()).isEqualTo(202);
        worker.runOnce();

        assertThat(status(doc)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForList("select id from document_chunks where document_id = ? order by chunk_index",
                UUID.class, UUID.fromString(doc))).isEqualTo(before);
        assertThat(api().post("/api/v1/documents/" + doc + "/retry", null, user.token()).status()).isEqualTo(409);
    }

    @Test
    void workspaceJobMonitorIsFilteredAndPrivate() {
        when(ai.extract(any(), anyString(), anyString()))
                .thenThrow(new AiServiceException("corrupt", "UNREADABLE", true, null));
        String doc = upload("j.txt", "content j");
        worker.runOnce();

        TestApi.Response failed = api().get("/api/v1/workspaces/" + workspaceId + "/jobs?state=FAILED", user.token());
        assertThat(failed.json().get("totalElements").asInt()).isEqualTo(1);
        assertThat(failed.json().get("content").get(0).get("retryable").asBoolean()).isTrue();
        assertThat(failed.json().get("content").get(0).get("documentName").asString()).isEqualTo("j.txt");

        Session other = api().newUser();
        assertThat(api().get("/api/v1/workspaces/" + workspaceId + "/jobs", other.token()).status()).isEqualTo(404);
        assertThat(api().get("/api/v1/documents/" + doc + "/jobs", other.token()).status()).isEqualTo(404);
        assertThat(api().post("/api/v1/documents/" + doc + "/retry", null, other.token()).status()).isEqualTo(404);
    }

    @Test
    void vectorCleanupIsRecordedWithTheDeleteAndRetriedUntilItSucceeds() {
        String doc = upload("k.txt", "content k");
        worker.runOnce();
        assertThat(api().delete("/api/v1/documents/" + doc, user.token()).status()).isEqualTo(204);
        assertThat(jdbc.queryForObject("select count(*) from pending_vector_deletions where document_id = ?",
                Integer.class, UUID.fromString(doc))).isEqualTo(1);

        doThrow(new AiServiceException("down", "UNREACHABLE", false, null)).when(ai).deleteVectors(anyList());
        janitor.sweep();
        assertThat(jdbc.queryForObject("select attempts from pending_vector_deletions where document_id = ?",
                Integer.class, UUID.fromString(doc))).isEqualTo(1);

        reset(ai);
        assertThat(janitor.sweep()).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from pending_vector_deletions where document_id = ?",
                Integer.class, UUID.fromString(doc))).isZero();
    }
}
