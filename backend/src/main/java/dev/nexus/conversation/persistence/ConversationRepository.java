/*
 * Data access for conversations. Listing is always by owner + workspace (served by ix_conversations_owner).
 */
package dev.nexus.conversation.persistence;

import dev.nexus.conversation.domain.Conversation;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConversationRepository extends JpaRepository<Conversation, UUID> {

    Page<Conversation> findByUserIdAndWorkspaceIdOrderByUpdatedAtDesc(UUID userId, UUID workspaceId, Pageable pageable);
}
