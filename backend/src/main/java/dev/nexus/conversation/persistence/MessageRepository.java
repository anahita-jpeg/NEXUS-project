/*
 * Data access for conversation messages (full transcript, and the recent turns used as answer context).
 */
package dev.nexus.conversation.persistence;

import dev.nexus.conversation.domain.Message;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageRepository extends JpaRepository<Message, UUID> {

    List<Message> findByConversationIdOrderByCreatedAtAsc(UUID conversationId);

    List<Message> findTop10ByConversationIdOrderByCreatedAtDesc(UUID conversationId);
}
