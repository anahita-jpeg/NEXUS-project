/*
 * The background worker: polls the queue, runs jobs with bounded concurrency, and decides each job's outcome.
 *
 * Loop (every pollInterval, on Spring's scheduler thread):
 *   1. recoverExpiredLeases(): take back jobs from crashed/hung workers (restart recovery)
 *   2. while a worker slot is free: claim() the next due job (atomic, SKIP LOCKED) and hand it to the pool
 *
 * Running one job:
 *   PROCESSING → pipeline stages (each renews the lease) → COMPLETED + job SUCCEEDED
 *   Permanent failure            → document FAILED, job FAILED
 *   Transient failure, tries left → document QUEUED, job QUEUED with run_after = now + backoff
 *   Transient failure, no tries   → document FAILED, job FAILED
 *
 * Bounded concurrency: a Semaphore with `concurrency` permits. The pool has the same number of threads, so the
 * machine never processes more documents at once than configured, however many are queued.
 *
 * Graceful shutdown: on stop, no new jobs are claimed, and running ones get 30 s to finish. Anything still running
 * when the JVM exits keeps its lease until expiry, and then the recovery sweep of the next start re-queues it.
 */
package dev.nexus.processing.application;

import dev.nexus.document.domain.DocumentStatus;
import dev.nexus.processing.persistence.JobQueue;
import dev.nexus.processing.persistence.JobQueue.ClaimedJob;
import jakarta.annotation.PreDestroy;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ProcessingWorker {

    private static final Logger log = LoggerFactory.getLogger(ProcessingWorker.class);

    private final JobQueue queue;
    private final DocumentPipeline pipeline;
    private final DocumentProgress progress;
    private final ProcessingProperties props;
    private final ProcessingMetrics metrics;
    private final Clock clock;
    private final String workerId;
    private final Semaphore slots;
    private final ExecutorService pool;
    private final AtomicBoolean stopping = new AtomicBoolean(false);

    public ProcessingWorker(JobQueue queue, DocumentPipeline pipeline, DocumentProgress progress,
            ProcessingProperties props, ProcessingMetrics metrics, Clock clock) {
        this.queue = queue;
        this.pipeline = pipeline;
        this.progress = progress;
        this.props = props;
        this.metrics = metrics;
        this.clock = clock;
        this.workerId = hostName() + ":" + ProcessHandle.current().pid() + ":" + UUID.randomUUID().toString().substring(0, 8);
        this.slots = new Semaphore(props.concurrency());
        AtomicInteger n = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(props.concurrency(), r -> {
            Thread t = new Thread(r, "nexus-job-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        metrics.bindWorkerSlots(props.concurrency(), () -> props.concurrency() - slots.availablePermits());
    }

    /** Scheduled poll. Disabled with nexus.processing.enabled=false (tests drive the worker via runOnce()). */
    @Scheduled(fixedDelayString = "${nexus.processing.poll-interval}", initialDelayString = "${nexus.processing.poll-interval}")
    void poll() {
        if (!props.enabled() || stopping.get()) {
            return;
        }
        try {
            recover();
            while (!stopping.get() && slots.tryAcquire()) {
                Optional<ClaimedJob> job = queue.claim(workerId, clock.instant(), props.lease());
                if (job.isEmpty()) {
                    slots.release();
                    return;
                }
                pool.submit(() -> {
                    try {
                        execute(job.get());
                    } finally {
                        slots.release();
                    }
                });
            }
        } catch (RuntimeException e) {
            // Never let one bad poll kill the scheduler; e.g. the DB is briefly unavailable.
            log.error("Processing poll failed", e);
        }
    }

    /** Synchronously recovers, claims and runs at most one job in the calling thread. Returns true if a job ran. */
    public boolean runOnce() {
        recover();
        Optional<ClaimedJob> job = queue.claim(workerId, clock.instant(), props.lease());
        job.ifPresent(this::execute);
        return job.isPresent();
    }

    public void recover() {
        for (JobQueue.RecoveredJob r : queue.recoverExpiredLeases(clock.instant())) {
            log.warn("Recovered job {} for document {} after lease expiry -> {}", r.jobId(), r.documentId(), r.newState());
            metrics.recordRecovery(r.newState());
            if ("FAILED".equals(r.newState())) {
                progress.fail(r.documentId(), "Processing was interrupted too many times");
            } else {
                progress.requeue(r.documentId());
            }
        }
    }

    void execute(ClaimedJob job) {
        MDC.put("requestId", "job-" + job.jobId().toString().substring(0, 8));
        long started = System.nanoTime();
        log.info("Job {} started for document {} (attempt {}/{})", job.jobId(), job.documentId(), job.attempts(), job.maxAttempts());
        try {
            if (!progress.moveTo(job.documentId(), DocumentStatus.PROCESSING)) {
                throw new DocumentGone();
            }
            pipeline.run(job.documentId(), stage -> {
                if (!queue.renewLease(job.jobId(), workerId, clock.instant(), props.lease())) {
                    throw new LeaseLost();
                }
                if (!progress.moveTo(job.documentId(), stage)) {
                    throw new DocumentGone();
                }
            });
            progress.moveTo(job.documentId(), DocumentStatus.COMPLETED);
            queue.succeed(job.jobId(), workerId, clock.instant());
            metrics.recordRun(ProcessingMetrics.Outcome.SUCCEEDED, started);
            log.info("Job {} succeeded in {} ms", job.jobId(), (System.nanoTime() - started) / 1_000_000);
        } catch (DocumentGone e) {
            // The document (and, by FK cascade, this job row) was deleted while we worked. Nothing left to update.
            metrics.recordRun(ProcessingMetrics.Outcome.ABANDONED, started);
            log.info("Job {} stopped: document {} was deleted", job.jobId(), job.documentId());
        } catch (LeaseLost e) {
            // Another worker took over after our lease expired (we were too slow). Leave the job to it.
            metrics.recordRun(ProcessingMetrics.Outcome.ABANDONED, started);
            log.warn("Job {} lost its lease; abandoning this run", job.jobId());
        } catch (RuntimeException e) {
            metrics.recordRun(handleFailure(job, e), started);
        } finally {
            MDC.remove("requestId");
        }
    }

    /** Retries or fails the job; returns which of the two it did. */
    private ProcessingMetrics.Outcome handleFailure(ClaimedJob job, RuntimeException e) {
        boolean permanent = e instanceof ProcessingFailure pf && pf.isPermanent();
        String reason = e instanceof ProcessingFailure ? e.getMessage() : "Unexpected error: " + e.getClass().getSimpleName();
        Instant now = clock.instant();
        if (!permanent && job.attempts() < job.maxAttempts()) {
            Instant runAfter = now.plus(Backoff.delay(job.attempts(), props.backoffBase(), props.backoffMax()));
            log.warn("Job {} attempt {}/{} failed (will retry at {}): {}", job.jobId(), job.attempts(), job.maxAttempts(), runAfter, reason, e);
            queue.retryLater(job.jobId(), workerId, runAfter, reason, now);
            progress.requeue(job.documentId());
            return ProcessingMetrics.Outcome.RETRIED;
        } else {
            log.warn("Job {} failed permanently after {} attempt(s): {}", job.jobId(), job.attempts(), reason, permanent ? null : e);
            queue.fail(job.jobId(), workerId, reason, now);
            progress.fail(job.documentId(), reason);
            return ProcessingMetrics.Outcome.FAILED;
        }
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        stopping.set(true);
        pool.shutdown();
        if (!pool.awaitTermination(30, TimeUnit.SECONDS)) {
            log.warn("Jobs still running at shutdown; their leases will expire and they will be recovered on next start");
            pool.shutdownNow();
        }
    }

    public String workerId() {
        return workerId;
    }

    private static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "unknown-host";
        }
    }

    private static final class DocumentGone extends RuntimeException {
    }

    private static final class LeaseLost extends RuntimeException {
    }
}
