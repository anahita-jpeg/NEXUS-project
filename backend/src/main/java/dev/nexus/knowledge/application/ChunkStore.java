/*
 * Transactional writes of pipeline results into PostgreSQL.
 *
 * replaceChunks() is delete-then-insert in ONE transaction: readers see either the old chunk set or the new one,
 * never a mix. Running it twice with the same input gives the same rows (same deterministic ids). That is the
 * idempotency the retry/recovery logic relies on.
 */
package dev.nexus.knowledge.application;

import dev.nexus.document.domain.Document;
import dev.nexus.document.persistence.DocumentRepository;
import dev.nexus.knowledge.domain.DocumentChunk;
import dev.nexus.knowledge.persistence.DocumentChunkRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class ChunkStore {

    private final DocumentChunkRepository chunks;
    private final DocumentRepository documents;

    public ChunkStore(DocumentChunkRepository chunks, DocumentRepository documents) {
        this.chunks = chunks;
        this.documents = documents;
    }

    @Transactional
    public void recordExtraction(UUID documentId, Integer pageCount) {
        documents.findById(documentId).ifPresent(d -> d.recordExtraction(pageCount));
    }

    /** Returns the stored chunks (in order), or an empty list if the document was deleted meanwhile. */
    @Transactional
    public List<DocumentChunk> replaceChunks(UUID documentId, List<AiServiceClient.Chunk> newChunks) {
        Document doc = documents.findById(documentId).orElse(null);
        if (doc == null) {
            return List.of();
        }
        chunks.deleteByDocumentId(documentId);
        chunks.flush();
        List<DocumentChunk> rows = newChunks.stream()
                .map(c -> new DocumentChunk(documentId, doc.getWorkspaceId(), doc.getProjectId(), c.index(), c.text(),
                        c.page(), c.section(), c.startOffset(), c.endOffset()))
                .toList();
        chunks.saveAll(rows);
        doc.recordChunkCount(rows.size());
        return rows;
    }
}
