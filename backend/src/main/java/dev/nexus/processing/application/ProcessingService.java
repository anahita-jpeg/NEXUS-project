/*
 * Creating jobs and the user-facing job operations (status history, manual retry, re-index, workspace monitor).
 *
 * onDocumentUploaded runs synchronously INSIDE the upload transaction (a plain @EventListener runs in the publisher's
 * thread and transaction). The document row and its job row therefore commit together or not at all. This is the
 * "transactional enqueue" that makes a separate message broker plus outbox unnecessary (ADR-0002).
 *
 * Duplicate-job prevention: the partial unique index ux_jobs_one_active_per_document rejects a second QUEUED/RUNNING
 * job for the same document. If two retry clicks race, one gets a 409 instead of both processing the document.
 */
package dev.nexus.processing.application;

import dev.nexus.document.application.DocumentEvents.DocumentUploaded;
import dev.nexus.document.application.DocumentService;
import dev.nexus.document.domain.Document;
import dev.nexus.document.domain.DocumentStatus;
import dev.nexus.document.persistence.DocumentRepository;
import dev.nexus.platform.web.ApiException;
import dev.nexus.processing.domain.ProcessingJob;
import dev.nexus.processing.persistence.JobQueue;
import dev.nexus.processing.persistence.ProcessingJobRepository;
import dev.nexus.workspace.application.WorkspaceAccess;
import dev.nexus.workspace.domain.WorkspaceRole;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProcessingService {

    private final JobQueue queue;
    private final ProcessingJobRepository jobs;
    private final DocumentRepository documents;
    private final DocumentService documentService;
    private final WorkspaceAccess access;
    private final ProcessingProperties props;
    private final Clock clock;

    public ProcessingService(JobQueue queue, ProcessingJobRepository jobs, DocumentRepository documents,
            DocumentService documentService, WorkspaceAccess access, ProcessingProperties props, Clock clock) {
        this.queue = queue;
        this.jobs = jobs;
        this.documents = documents;
        this.documentService = documentService;
        this.access = access;
        this.props = props;
        this.clock = clock;
    }

    @EventListener
    public void onDocumentUploaded(DocumentUploaded event) {
        Document doc = documents.findById(event.documentId()).orElseThrow();
        enqueue(doc, ProcessingJob.Kind.PROCESS);
    }

    /** Manual retry of a FAILED document: a fresh job with a fresh attempt budget. */
    @Transactional
    public Document retry(UUID userId, UUID documentId) {
        Document doc = documentService.requireDocument(userId, documentId, WorkspaceRole.EDITOR);
        if (doc.getStatus() != DocumentStatus.FAILED) {
            throw ApiException.conflict("Only failed documents can be retried (current status: " + doc.getStatus() + ")");
        }
        enqueue(doc, ProcessingJob.Kind.PROCESS);
        return doc;
    }

    /** Re-runs the pipeline for a COMPLETED document, e.g. after changing the chunking or embedding settings. */
    @Transactional
    public Document reindex(UUID userId, UUID documentId) {
        Document doc = documentService.requireDocument(userId, documentId, WorkspaceRole.EDITOR);
        if (doc.getStatus() != DocumentStatus.COMPLETED) {
            throw ApiException.conflict("Only completed documents can be re-indexed (current status: " + doc.getStatus() + ")");
        }
        enqueue(doc, ProcessingJob.Kind.REINDEX);
        return doc;
    }

    @Transactional(readOnly = true)
    public List<ProcessingJob> jobsForDocument(UUID userId, UUID documentId) {
        documentService.requireDocument(userId, documentId, WorkspaceRole.VIEWER);
        return jobs.findByDocumentIdOrderByCreatedAtDesc(documentId);
    }

    @Transactional(readOnly = true)
    public Page<ProcessingJob> jobsForWorkspace(UUID userId, UUID workspaceId, ProcessingJob.State state, int page, int size) {
        access.require(workspaceId, userId, WorkspaceRole.VIEWER);
        PageRequest pageable = PageRequest.of(page, size);
        return state == null ? jobs.findByWorkspace(workspaceId, pageable) : jobs.findByWorkspaceAndState(workspaceId, state, pageable);
    }

    /** Filenames for the given documents in ONE query (job lists show names, not ids). Missing = deleted. */
    @Transactional(readOnly = true)
    public java.util.Map<UUID, String> documentNames(java.util.Collection<UUID> documentIds) {
        if (documentIds.isEmpty()) {
            return java.util.Map.of();
        }
        return documents.findByIdIn(documentIds).stream()
                .collect(java.util.stream.Collectors.toMap(Document::getId, Document::getOriginalFilename));
    }

    private void enqueue(Document doc, ProcessingJob.Kind kind) {
        try {
            queue.enqueue(UUID.randomUUID(), doc.getId(), kind.name(), props.maxAttempts(), clock.instant());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("The document already has a pending job");
        }
        doc.transitionTo(DocumentStatus.QUEUED);
        documents.flush();
    }
}
