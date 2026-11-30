/*
 * Data access for citation snapshots, loaded in one query for all messages of a conversation (no N+1 queries).
 */
package dev.nexus.conversation.persistence;

import dev.nexus.conversation.domain.Citation;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CitationRepository extends JpaRepository<Citation, UUID> {

    List<Citation> findByMessageIdInOrderByRefAsc(Collection<UUID> messageIds);
}
