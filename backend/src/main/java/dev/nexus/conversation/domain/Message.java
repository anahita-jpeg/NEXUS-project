/*
 * One turn of a conversation. USER messages hold the question; ASSISTANT messages hold the answer plus how it was
 * produced (provider/model) and whether it is grounded in cited evidence.
 */
package dev.nexus.conversation.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "messages")
public class Message {

    public enum Role { USER, ASSISTANT }

    @Id
    private UUID id;

    @Column(name = "conversation_id", nullable = false, updatable = false)
    private UUID conversationId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Role role;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    private Boolean grounded;

    @Column(length = 50)
    private String provider;

    @Column(length = 100)
    private String model;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Message() {
    }

    private Message(UUID conversationId, Role role, String content, Boolean grounded, String provider, String model,
            Instant createdAt) {
        this.id = UUID.randomUUID();
        this.conversationId = conversationId;
        this.role = role;
        this.content = content;
        this.grounded = grounded;
        this.provider = provider;
        this.model = model;
        this.createdAt = createdAt;
    }

    public static Message user(UUID conversationId, String content, Instant at) {
        return new Message(conversationId, Role.USER, content, null, null, null, at);
    }

    public static Message assistant(UUID conversationId, String content, boolean grounded, String provider, String model,
            Instant at) {
        return new Message(conversationId, Role.ASSISTANT, content, grounded, provider, model, at);
    }

    public UUID getId() { return id; }
    public UUID getConversationId() { return conversationId; }
    public Role getRole() { return role; }
    public String getContent() { return content; }
    public Boolean getGrounded() { return grounded; }
    public String getProvider() { return provider; }
    public String getModel() { return model; }
    public Instant getCreatedAt() { return createdAt; }
}
