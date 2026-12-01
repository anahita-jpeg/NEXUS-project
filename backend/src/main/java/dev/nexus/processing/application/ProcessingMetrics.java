/*
 * Processing-engine metrics (docs/OBSERVABILITY.md §Backend metrics). Exposed by Prometheus as:
 *
 *   nexus_processing_job_duration_seconds_{bucket,count,sum}{outcome}   one observation per finished run
 *       outcome = succeeded | retried | failed | abandoned  (abandoned: document deleted, or lease lost mid-run)
 *   nexus_processing_jobs_recovered_total{result}                       lease-expiry recoveries (requeued | failed)
 *   nexus_processing_queue_jobs{state}                                  queued | due | running
 *   nexus_processing_queue_oldest_due_age_seconds                       how long the oldest claimable job has waited
 *   nexus_processing_workers_busy / nexus_processing_workers_capacity   slot usage of THIS instance
 *
 * Labels are fixed, small enums: no document, job or user ids ever become label values (cardinality stays constant).
 *
 * The queue gauges read the database. Prometheus evaluates each gauge on every scrape, so the values are cached for
 * a few seconds: one scrape costs at most one aggregate query on the partial indexes, never one per gauge. A failing
 * query (database down) leaves the last values in place and is logged at DEBUG; it must never fail the scrape.
 */
package dev.nexus.processing.application;

import dev.nexus.processing.persistence.JobQueue;
import dev.nexus.processing.persistence.JobQueue.QueueStats;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.ToDoubleFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class ProcessingMetrics {

    private static final Logger log = LoggerFactory.getLogger(ProcessingMetrics.class);
    static final Duration STATS_TTL = Duration.ofSeconds(5);

    /** How one run of a job ended. Lower-case names are the Prometheus label values. */
    public enum Outcome {
        SUCCEEDED, RETRIED, FAILED, ABANDONED;

        String label() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    private final MeterRegistry registry;
    private final JobQueue queue;
    private final Clock clock;
    private final Counter recoveredRequeued;
    private final Counter recoveredFailed;
    private final Map<Outcome, Timer> durations = new EnumMap<>(Outcome.class);

    private volatile QueueStats stats = new QueueStats(0, 0, 0, 0);
    private volatile Instant statsReadAt = Instant.MIN;

    public ProcessingMetrics(MeterRegistry registry, JobQueue queue, Clock clock) {
        this.registry = registry;
        this.queue = queue;
        this.clock = clock;
        this.recoveredRequeued = recovered("requeued");
        this.recoveredFailed = recovered("failed");
        // Registered up front so every outcome series exists (at 0) from start-up; rate() and alerts then work
        // before the first failure ever happens.
        for (Outcome outcome : Outcome.values()) {
            durations.put(outcome, Timer.builder("nexus.processing.job.duration")
                    .description("Wall-clock time of one job run, from claim to its outcome")
                    .tag("outcome", outcome.label())
                    .register(registry));
        }
        queueGauge("queued", QueueStats::queued);
        queueGauge("due", QueueStats::due);
        queueGauge("running", QueueStats::running);
        Gauge.builder("nexus.processing.queue.oldest.due.age", this, m -> m.current().oldestDueAgeSeconds())
                .description("Seconds the oldest claimable (due) job has been waiting; 0 when nothing is due")
                .baseUnit("seconds")
                .register(registry);
    }

    /** Called once by the worker, which owns the slots. */
    void bindWorkerSlots(int capacity, IntSupplier busy) {
        Gauge.builder("nexus.processing.workers.capacity", () -> capacity)
                .description("Concurrent jobs this instance may run").register(registry);
        Gauge.builder("nexus.processing.workers.busy", () -> busy.getAsInt())
                .description("Jobs this instance is running right now").register(registry);
    }

    void recordRun(Outcome outcome, long startedNanos) {
        durations.get(outcome).record(Duration.ofNanos(System.nanoTime() - startedNanos));
    }

    void recordRecovery(String newState) {
        ("FAILED".equals(newState) ? recoveredFailed : recoveredRequeued).increment();
    }

    private Counter recovered(String result) {
        return Counter.builder("nexus.processing.jobs.recovered")
                .description("Jobs taken back from a worker whose lease expired (crash, restart or hang)")
                .tag("result", result)
                .register(registry);
    }

    private void queueGauge(String state, ToDoubleFunction<QueueStats> value) {
        Gauge.builder("nexus.processing.queue.jobs", this, m -> value.applyAsDouble(m.current()))
                .description("Processing jobs by state: queued (all), due (claimable now), running")
                .tag("state", state)
                .register(registry);
    }

    /** The cached queue stats, refreshed when older than STATS_TTL. */
    QueueStats current() {
        Instant now = clock.instant();
        if (statsReadAt.plus(STATS_TTL).isBefore(now)) {
            synchronized (this) {
                if (statsReadAt.plus(STATS_TTL).isBefore(now)) {
                    try {
                        stats = queue.stats(now);
                    } catch (RuntimeException e) {
                        log.debug("Could not read processing queue stats; keeping the last values", e);
                    }
                    statsReadAt = now;
                }
            }
        }
        return stats;
    }
}
