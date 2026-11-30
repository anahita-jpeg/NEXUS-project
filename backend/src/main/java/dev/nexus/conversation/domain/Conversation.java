/*
 * A question-answering session in a workspace, owned by one user (other members of the workspace cannot read it).
 * An optional project id narrows retrieval to that project's documents.
 *
 * updatedAt is set explicitly (from the injected Clock) whenever a message is added or the title changes, so the
 * conversation list can be ordered by "last activity".
 */
package dev.nexus.conversation.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "conversations")
public class Conversation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "project_id")
    private UUID projectId;

    @Column(length = 200)
    private String title;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Conversation() {
    }

    public Conversation(UUID workspaceId, UUID userId, UUID projectId, String title, Instant now) {
        this.workspaceId = workspaceId;
        this.userId = userId;
        this.projectId = projectId;
        this.title = title;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void rename(String newTitle, Instant now) {
        this.title = newTitle;
        this.updatedAt = now;
    }

    /** Records activity; an untitled conversation is named after its first question. */
    public void recordActivity(String firstQuestion, Instant now) {
        if (title == null || title.isBlank()) {
            String t = firstQuestion.strip().replaceAll("\\s+", " ");
            title = t.length() > 80 ? t.substring(0, 77) + "..." : t;
        }
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getWorkspaceId() { return workspaceId; }
    public UUID getUserId() { return userId; }
    public UUID getProjectId() { return projectId; }
    public String getTitle() { return title; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
