/*
 * Metadata of one uploaded document. The file bytes are in StorageService under storageKey; text chunks are in
 * document_chunks (Phase 8); vectors are in Qdrant (Phase 9). This row is the authority that ties them together:
 * if the row is gone, any leftover chunk or vector is treated as invalid.
 */
package dev.nexus.document.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

@Entity
@Table(name = "documents")
public class Document {

    /** Assigned by the application (not generated on insert), because the storage key is derived from it before saving. */
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "uploaded_by", updatable = false)
    private UUID uploadedBy;

    @Column(name = "original_filename", nullable = false, length = 255)
    private String originalFilename;

    @Column(name = "storage_key", nullable = false, length = 200, updatable = false)
    private String storageKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "file_type", nullable = false, length = 8)
    private FileType fileType;

    @Column(name = "content_type", nullable = false, length = 100)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(nullable = false, length = 64)
    private String sha256;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private DocumentStatus status;

    @Column(name = "page_count")
    private Integer pageCount;

    @Column(name = "chunk_count", nullable = false)
    private int chunkCount;

    @Column(name = "error_message", length = 500)
    private String errorMessage;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Document() {
    }

    public Document(UUID id, UUID workspaceId, UUID projectId, UUID uploadedBy, String originalFilename,
            String storageKey, FileType fileType, long sizeBytes, String sha256) {
        this.id = id;
        this.workspaceId = workspaceId;
        this.projectId = projectId;
        this.uploadedBy = uploadedBy;
        this.originalFilename = originalFilename;
        this.storageKey = storageKey;
        this.fileType = fileType;
        this.contentType = fileType.contentType();
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
        this.status = DocumentStatus.UPLOADED;
    }

    /** All status changes go through here, so the state machine in DocumentStatus is always enforced. */
    public void transitionTo(DocumentStatus next) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateException("Illegal document transition " + status + " -> " + next + " for " + id);
        }
        this.status = next;
        if (next == DocumentStatus.QUEUED || next == DocumentStatus.COMPLETED) {
            this.errorMessage = null;
        }
    }

    public void markFailed(String error) {
        transitionTo(DocumentStatus.FAILED);
        this.errorMessage = error == null ? null : error.substring(0, Math.min(error.length(), 500));
    }

    public void recordExtraction(Integer pageCount) {
        this.pageCount = pageCount;
    }

    public void recordChunkCount(int chunkCount) {
        this.chunkCount = chunkCount;
    }

    public UUID getId() { return id; }
    public UUID getWorkspaceId() { return workspaceId; }
    public UUID getProjectId() { return projectId; }
    public String getOriginalFilename() { return originalFilename; }
    public String getStorageKey() { return storageKey; }
    public FileType getFileType() { return fileType; }
    public String getContentType() { return contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public String getSha256() { return sha256; }
    public DocumentStatus getStatus() { return status; }
    public Integer getPageCount() { return pageCount; }
    public int getChunkCount() { return chunkCount; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
