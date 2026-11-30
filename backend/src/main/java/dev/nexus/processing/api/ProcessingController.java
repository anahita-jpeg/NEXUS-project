/*
 * REST API for processing: per-document job history, manual retry, re-index, and a workspace-wide job monitor.
 */
package dev.nexus.processing.api;

import dev.nexus.document.api.DocumentController.DocumentResponse;
import dev.nexus.platform.security.CurrentUser;
import dev.nexus.platform.web.PageResponse;
import dev.nexus.processing.application.ProcessingService;
import dev.nexus.processing.domain.ProcessingJob;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Processing")
public class ProcessingController {

    /** documentName is null when the document has been deleted since the job ran. */
    public record JobResponse(UUID id, UUID documentId, String documentName, ProcessingJob.Kind kind,
            ProcessingJob.State state, int attempts, int maxAttempts, Instant runAfter, String lastError, Instant createdAt,
            Instant startedAt, Instant finishedAt, Long durationMs, boolean retryable) {
        static JobResponse from(ProcessingJob j, java.util.Map<UUID, String> names) {
            return new JobResponse(j.getId(), j.getDocumentId(), names.get(j.getDocumentId()), j.getKind(), j.getState(),
                    j.getAttempts(), j.getMaxAttempts(), j.getRunAfter(), j.getLastError(), j.getCreatedAt(),
                    j.getStartedAt(), j.getFinishedAt(), j.duration() == null ? null : j.duration().toMillis(), j.retryable());
        }
    }

    private final ProcessingService service;

    public ProcessingController(ProcessingService service) {
        this.service = service;
    }

    @GetMapping("/documents/{documentId}/jobs")
    @Operation(summary = "Processing job history of a document (newest first)")
    public List<JobResponse> documentJobs(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID documentId) {
        var jobs = service.jobsForDocument(CurrentUser.id(jwt), documentId);
        var names = service.documentNames(List.of(documentId));
        return jobs.stream().map(j -> JobResponse.from(j, names)).toList();
    }

    @PostMapping("/documents/{documentId}/retry")
    @Operation(summary = "Retry processing of a FAILED document")
    public ResponseEntity<DocumentResponse> retry(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID documentId) {
        return ResponseEntity.accepted().body(DocumentResponse.from(service.retry(CurrentUser.id(jwt), documentId)));
    }

    @PostMapping("/documents/{documentId}/reindex")
    @Operation(summary = "Re-run extraction, chunking and indexing for a COMPLETED document")
    public ResponseEntity<DocumentResponse> reindex(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID documentId) {
        return ResponseEntity.accepted().body(DocumentResponse.from(service.reindex(CurrentUser.id(jwt), documentId)));
    }

    @GetMapping("/workspaces/{workspaceId}/jobs")
    @Operation(summary = "All processing jobs in a workspace, optionally filtered by state")
    public PageResponse<JobResponse> workspaceJobs(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspaceId,
            @RequestParam(required = false) ProcessingJob.State state,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        var jobs = service.jobsForWorkspace(CurrentUser.id(jwt), workspaceId, state, page, size);
        var names = service.documentNames(jobs.getContent().stream().map(ProcessingJob::getDocumentId).distinct().toList());
        return PageResponse.of(jobs, j -> JobResponse.from(j, names));
    }
}
