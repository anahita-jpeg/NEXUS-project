/*
 * The real document pipeline, driven by ProcessingWorker for every job:
 *
 *   EXTRACTING : read the stored file → AI service /v1/extract → text segments with page/section
 *   CHUNKING   : AI service /v1/chunk → store chunks in PostgreSQL (replace, deterministic ids)
 *   EMBEDDING  : AI service /v1/embed in batches → one vector per chunk
 *   INDEXING   : AI service PUT /v1/vectors/documents/{id} → Qdrant points (delete-then-upsert)
 *
 * Failure mapping: AiServiceException(permanent) → ProcessingFailure.permanent (e.g. NO_TEXT for a scanned PDF);
 * everything else → transient, so the engine retries with backoff (AI service or Qdrant down, timeouts).
 *
 * Network calls happen OUTSIDE database transactions; ChunkStore opens short transactions only to write results.
 */
package dev.nexus.knowledge.application;

import dev.nexus.document.application.StorageService;
import dev.nexus.document.domain.Document;
import dev.nexus.document.domain.DocumentStatus;
import dev.nexus.knowledge.domain.DocumentChunk;
import dev.nexus.processing.application.DocumentPipeline;
import dev.nexus.processing.application.DocumentProgress;
import dev.nexus.processing.application.ProcessingFailure;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class AiDocumentPipeline implements DocumentPipeline {

    private static final Logger log = LoggerFactory.getLogger(AiDocumentPipeline.class);

    private final AiServiceClient ai;
    private final ChunkStore chunkStore;
    private final StorageService storage;
    private final DocumentProgress progress;
    private final AiServiceProperties props;

    public AiDocumentPipeline(AiServiceClient ai, ChunkStore chunkStore, StorageService storage,
            DocumentProgress progress, AiServiceProperties props) {
        this.ai = ai;
        this.chunkStore = chunkStore;
        this.storage = storage;
        this.progress = progress;
        this.props = props;
    }

    @Override
    public void run(UUID documentId, StageReporter reporter) {
        try {
            reporter.enter(DocumentStatus.EXTRACTING);
            Document doc = progress.load(documentId);
            if (doc == null) {
                return;   // deleted between stages; the reporter will notice at the next enter()
            }
            AiServiceClient.Extraction extraction = ai.extract(readFile(doc), doc.getFileType().name(), doc.getOriginalFilename());
            chunkStore.recordExtraction(documentId, extraction.pageCount());

            reporter.enter(DocumentStatus.CHUNKING);
            List<DocumentChunk> chunks = chunkStore.replaceChunks(documentId, ai.chunk(extraction.segments()).chunks());
            if (chunks.isEmpty()) {
                throw ProcessingFailure.permanent("The document produced no text chunks");
            }

            reporter.enter(DocumentStatus.EMBEDDING);
            List<AiServiceClient.VectorPoint> points = new ArrayList<>(chunks.size());
            for (int start = 0; start < chunks.size(); start += props.embedBatchSize()) {
                List<DocumentChunk> batch = chunks.subList(start, Math.min(chunks.size(), start + props.embedBatchSize()));
                List<List<Float>> vectors = ai.embedDocuments(batch.stream().map(DocumentChunk::getText).toList()).vectors();
                if (vectors.size() != batch.size()) {
                    throw ProcessingFailure.transientFailure("Embedding count mismatch", null);
                }
                for (int i = 0; i < batch.size(); i++) {
                    points.add(new AiServiceClient.VectorPoint(batch.get(i).getId(), batch.get(i).getChunkIndex(), vectors.get(i)));
                }
            }

            reporter.enter(DocumentStatus.INDEXING);
            ai.indexDocument(documentId, doc.getWorkspaceId(), doc.getProjectId(), points);
            log.info("Indexed document {}: {} chunks, {} pages", documentId, chunks.size(), extraction.pageCount());
        } catch (AiServiceException e) {
            if (e.isPermanent()) {
                throw ProcessingFailure.permanent(e.getMessage());
            }
            throw ProcessingFailure.transientFailure("AI service: " + e.getMessage(), e);
        }
    }

    private byte[] readFile(Document doc) {
        try (InputStream in = storage.open(doc.getStorageKey())) {
            return in.readAllBytes();
        } catch (NoSuchFileException e) {
            throw ProcessingFailure.permanent("The stored file is missing");
        } catch (IOException e) {
            throw ProcessingFailure.transientFailure("Could not read the stored file", e);
        }
    }
}
