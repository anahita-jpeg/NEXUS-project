/*
 * The PostgreSQL-backed job queue: every state change of a job, written as single atomic SQL statements.
 *
 * Why plain SQL (JdbcTemplate) instead of JPA here: the claim needs `FOR UPDATE SKIP LOCKED` and `RETURNING`, and
 * each transition must be one UPDATE ... WHERE state = <expected>, so two actors cannot both "win" a transition.
 * JPA's load-modify-save pattern would open a race window between the read and the write.
 *
 * Concurrency walk-through of claim():
 *   Worker A and worker B run the inner SELECT at the same moment. A locks the first QUEUED row. B, seeing that
 *   row locked, SKIPS it (instead of waiting) and locks the next one. Each UPDATE then flips its row to RUNNING
 *   and stamps a lease. No job is handed out twice, and no worker blocks another.
 */
package dev.nexus.processing.persistence;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JobQueue {

    /** What a worker needs to run a claimed job. */
    public record ClaimedJob(UUID jobId, UUID documentId, String kind, int attempts, int maxAttempts) {
    }

    /** A job whose lease expired, and whether it was requeued or given up. */
    public record RecoveredJob(UUID jobId, UUID documentId, String newState) {
    }

    private final JdbcTemplate jdbc;

    public JobQueue(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void enqueue(UUID jobId, UUID documentId, String kind, int maxAttempts, Instant now) {
        jdbc.update("""
                insert into processing_jobs (id, document_id, kind, state, attempts, max_attempts, run_after, created_at, updated_at)
                values (?, ?, ?, 'QUEUED', 0, ?, ?, ?, ?)
                """, jobId, documentId, kind, maxAttempts, ts(now), ts(now), ts(now));
    }

    /** Atomically takes the oldest due job and leases it to `workerId`. Empty if nothing is due. */
    public Optional<ClaimedJob> claim(String workerId, Instant now, Duration lease) {
        List<ClaimedJob> rows = jdbc.query("""
                update processing_jobs j
                   set state = 'RUNNING', attempts = j.attempts + 1, locked_by = ?, locked_until = ?,
                       started_at = coalesce(j.started_at, ?), updated_at = ?
                 where j.id = (select id from processing_jobs
                                where state = 'QUEUED' and run_after <= ?
                                order by run_after
                                limit 1
                                for update skip locked)
                returning j.id, j.document_id, j.kind, j.attempts, j.max_attempts
                """,
                (rs, i) -> new ClaimedJob(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getInt(4), rs.getInt(5)),
                workerId, ts(now.plus(lease)), ts(now), ts(now), ts(now));
        return rows.stream().findFirst();
    }

    /** Extends the lease while the job makes progress. False if this worker no longer owns the job. */
    public boolean renewLease(UUID jobId, String workerId, Instant now, Duration lease) {
        return jdbc.update("update processing_jobs set locked_until = ?, updated_at = ? where id = ? and state = 'RUNNING' and locked_by = ?",
                ts(now.plus(lease)), ts(now), jobId, workerId) == 1;
    }

    /** last_error is kept on purpose: "succeeded on attempt 2 after <error>" is useful monitoring history. */
    public boolean succeed(UUID jobId, String workerId, Instant now) {
        return jdbc.update("""
                update processing_jobs set state = 'SUCCEEDED', locked_by = null, locked_until = null,
                       finished_at = ?, updated_at = ?
                 where id = ? and state = 'RUNNING' and locked_by = ?
                """, ts(now), ts(now), jobId, workerId) == 1;
    }

    /** Puts the job back in the queue, claimable again after `runAfter` (exponential backoff). */
    public boolean retryLater(UUID jobId, String workerId, Instant runAfter, String error, Instant now) {
        return jdbc.update("""
                update processing_jobs set state = 'QUEUED', locked_by = null, locked_until = null, run_after = ?,
                       last_error = ?, updated_at = ?
                 where id = ? and state = 'RUNNING' and locked_by = ?
                """, ts(runAfter), truncate(error), ts(now), jobId, workerId) == 1;
    }

    public boolean fail(UUID jobId, String workerId, String error, Instant now) {
        return jdbc.update("""
                update processing_jobs set state = 'FAILED', locked_by = null, locked_until = null, last_error = ?,
                       finished_at = ?, updated_at = ?
                 where id = ? and state = 'RUNNING' and locked_by = ?
                """, truncate(error), ts(now), ts(now), jobId, workerId) == 1;
    }

    /**
     * Restart/crash recovery: RUNNING jobs whose lease expired belong to a worker that died (or hung). They are
     * requeued, or FAILED if they have used all their attempts, so a job can never stay stuck forever.
     */
    public List<RecoveredJob> recoverExpiredLeases(Instant now) {
        return jdbc.query("""
                update processing_jobs
                   set state = case when attempts >= max_attempts then 'FAILED' else 'QUEUED' end,
                       last_error = coalesce(last_error, '') ||
                                    case when last_error is null then '' else ' | ' end ||
                                    'worker lease expired (crash or restart)',
                       finished_at = case when attempts >= max_attempts then ?::timestamptz else null end,
                       locked_by = null, locked_until = null, run_after = ?, updated_at = ?
                 where state = 'RUNNING' and locked_until < ?
                returning id, document_id, state
                """,
                (rs, i) -> new RecoveredJob(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3)),
                ts(now), ts(now), ts(now), ts(now));
    }

    /** A point-in-time view of the queue, for metrics. */
    public record QueueStats(long queued, long due, long running, double oldestDueAgeSeconds) {
    }

    /**
     * One aggregate query over the active rows only. `queued` counts every QUEUED job (including those waiting out
     * a retry backoff); `due` only those claimable now. The oldest due job's age is the "is the worker keeping up?"
     * signal: it grows when jobs wait although they could run. 0 when nothing is due.
     */
    public QueueStats stats(Instant now) {
        return jdbc.queryForObject("""
                select count(*) filter (where state = 'QUEUED'),
                       count(*) filter (where state = 'QUEUED' and run_after <= ?),
                       count(*) filter (where state = 'RUNNING'),
                       coalesce(extract(epoch from (?::timestamptz - min(run_after) filter (where state = 'QUEUED' and run_after <= ?))), 0)
                  from processing_jobs
                 where state in ('QUEUED', 'RUNNING')
                """,
                (rs, i) -> new QueueStats(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getDouble(4)),
                ts(now), ts(now), ts(now));
    }

    private static Timestamp ts(Instant i) {
        return Timestamp.from(i);
    }

    private static String truncate(String s) {
        return s == null ? null : s.substring(0, Math.min(1000, s.length()));
    }
}
