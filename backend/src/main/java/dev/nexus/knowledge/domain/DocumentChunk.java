/*
 * One searchable passage of a document, with its location (page/section/offsets) for citations.
 * PostgreSQL holds the authoritative text; Qdrant holds only the vector, under the same id.
 */
package dev.nexus.knowledge.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;

@Entity
@Table(name = "document_chunks")
public class DocumentChunk {

    @Id
    private UUID id;

    @Column(name = "document_id", nullable = false, updatable = false)
    private UUID documentId;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "chunk_index", nullable = false)
    private int chunkIndex;

    @Column(nullable = false, columnDefinition = "text")
    private String text;

    @Column(name = "page_number")
    private Integer pageNumber;

    @Column(length = 200)
    private String section;

    @Column(name = "start_offset", nullable = false)
    private int startOffset;

    @Column(name = "end_offset", nullable = false)
    private int endOffset;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DocumentChunk() {
    }

    public DocumentChunk(UUID documentId, UUID workspaceId, UUID projectId, int chunkIndex, String text,
            Integer pageNumber, String section, int startOffset, int endOffset) {
        this.id = idFor(documentId, chunkIndex);
        this.documentId = documentId;
        this.workspaceId = workspaceId;
        this.projectId = projectId;
        this.chunkIndex = chunkIndex;
        this.text = text;
        this.pageNumber = pageNumber;
        this.section = section == null ? null : section.substring(0, Math.min(200, section.length()));
        this.startOffset = startOffset;
        this.endOffset = endOffset;
    }

    /** Name-based (type 3) UUID: the same document + index always gives the same id. */
    public static UUID idFor(UUID documentId, int chunkIndex) {
        return UUID.nameUUIDFromBytes((documentId + ":" + chunkIndex).getBytes(StandardCharsets.UTF_8));
    }

    public UUID getId() { return id; }
    public UUID getDocumentId() { return documentId; }
    public UUID getWorkspaceId() { return workspaceId; }
    public UUID getProjectId() { return projectId; }
    public int getChunkIndex() { return chunkIndex; }
    public String getText() { return text; }
    public Integer getPageNumber() { return pageNumber; }
    public String getSection() { return section; }
    public int getStartOffset() { return startOffset; }
    public int getEndOffset() { return endOffset; }
}
