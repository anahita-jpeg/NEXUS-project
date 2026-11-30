/*
 * Keeps Qdrant consistent with PostgreSQL after deletions (index consistency and recovery).
 *
 *   1. Whenever documents are deleted (directly, or through a project/workspace), DocumentCleanup publishes
 *      DocumentsDeleting INSIDE the deleting transaction, and this class inserts one row per document into
 *      pending_vector_deletions. The deletion and the cleanup record commit together, or not at all.
 *   2. Periodically, sweep() asks the AI service to delete those documents' vectors and removes rows that succeed.
 *      If Qdrant/the AI service is down, rows stay queued with an attempt counter and are retried later.
 *
 * Even before the sweep runs, stale vectors are harmless: every search hit is re-checked against PostgreSQL
 * (DocumentChunkRepository.findAuthorized), and hits whose chunk/document is gone are dropped.
 */
package dev.nexus.knowledge.application;

import dev.nexus.document.application.DocumentEvents.DocumentsDeleting;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class VectorJanitor {

    private static final Logger log = LoggerFactory.getLogger(VectorJanitor.class);

    private final JdbcTemplate jdbc;
    private final AiServiceClient ai;
    private final boolean scheduled;

    public VectorJanitor(JdbcTemplate jdbc, AiServiceClient ai,
            @Value("${nexus.ai.vector-cleanup-enabled:true}") boolean scheduled) {
        this.jdbc = jdbc;
        this.ai = ai;
        this.scheduled = scheduled;
    }

    @EventListener
    void onDocumentsDeleting(DocumentsDeleting event) {
        for (UUID id : event.documentIds()) {
            jdbc.update("insert into pending_vector_deletions (document_id) values (?) on conflict do nothing", id);
        }
    }

    @Scheduled(fixedDelayString = "${nexus.ai.vector-cleanup-interval:30s}", initialDelayString = "10s")
    void scheduledSweep() {
        if (scheduled) {
            sweep();
        }
    }

    /** Returns how many documents' vectors were deleted in this sweep. */
    public int sweep() {
        List<UUID> pending = jdbc.queryForList(
                "select document_id from pending_vector_deletions order by created_at limit 500", UUID.class);
        if (pending.isEmpty()) {
            return 0;
        }
        UUID[] ids = pending.toArray(new UUID[0]);
        try {
            ai.deleteVectors(pending);
            jdbc.update("delete from pending_vector_deletions where document_id = any(?)", (Object) ids);
            log.info("Deleted vectors of {} removed document(s)", pending.size());
            return pending.size();
        } catch (RuntimeException e) {
            String reason = String.valueOf(e.getMessage());
            jdbc.update("update pending_vector_deletions set attempts = attempts + 1, last_error = ? where document_id = any(?)",
                    reason.substring(0, Math.min(500, reason.length())), ids);
            log.warn("Vector cleanup failed for {} document(s); will retry: {}", pending.size(), reason);
            return 0;
        }
    }
}
