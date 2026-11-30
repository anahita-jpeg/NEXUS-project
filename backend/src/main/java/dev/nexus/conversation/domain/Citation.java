/*
 * Evidence behind one [n] marker in an assistant answer: a snapshot of the passage (document name, page, section,
 * text excerpt) taken from the PostgreSQL chunk that was actually given to the answer model.
 */
package dev.nexus.conversation.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "citations")
public class Citation {

    private static final int SNIPPET_MAX = 1200;

    @Id
    private UUID id;

    @Column(name = "message_id", nullable = false, updatable = false)
    private UUID messageId;

    @Column(nullable = false)
    private int ref;

    @Column(name = "chunk_id")
    private UUID chunkId;

    @Column(name = "document_id")
    private UUID documentId;

    @Column(name = "document_name", nullable = false, length = 255)
    private String documentName;

    @Column(name = "page_number")
    private Integer pageNumber;

    @Column(length = 200)
    private String section;

    @Column(nullable = false, columnDefinition = "text")
    private String snippet;

    @Column(nullable = false)
    private double score;

    protected Citation() {
    }

    public Citation(UUID messageId, int ref, UUID chunkId, UUID documentId, String documentName, Integer pageNumber,
            String section, String text, double score) {
        this.id = UUID.randomUUID();
        this.messageId = messageId;
        this.ref = ref;
        this.chunkId = chunkId;
        this.documentId = documentId;
        this.documentName = documentName;
        this.pageNumber = pageNumber;
        this.section = section;
        this.snippet = text.length() > SNIPPET_MAX ? text.substring(0, SNIPPET_MAX) + "..." : text;
        this.score = score;
    }

    public UUID getMessageId() { return messageId; }
    public int getRef() { return ref; }
    public UUID getChunkId() { return chunkId; }
    public UUID getDocumentId() { return documentId; }
    public String getDocumentName() { return documentName; }
    public Integer getPageNumber() { return pageNumber; }
    public String getSection() { return section; }
    public String getSnippet() { return snippet; }
    public double getScore() { return score; }
}
