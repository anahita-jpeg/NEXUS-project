/*
 * REST API for documents: upload (multipart), list per project, metadata, download, delete.
 *
 * Download hardening: Content-Disposition "attachment" means the browser saves the file instead of rendering it;
 * the Content-Type comes from our detected type; Spring Security adds "X-Content-Type-Options: nosniff". Together
 * they stop an uploaded HTML/script file from executing in our origin (stored XSS via uploads).
 */
package dev.nexus.document.api;

import dev.nexus.document.application.DocumentService;
import dev.nexus.document.domain.Document;
import dev.nexus.document.domain.DocumentStatus;
import dev.nexus.document.domain.FileType;
import dev.nexus.platform.security.CurrentUser;
import dev.nexus.platform.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Documents")
public class DocumentController {

    public record DocumentResponse(UUID id, UUID workspaceId, UUID projectId, String filename, FileType fileType,
            long sizeBytes, DocumentStatus status, Integer pageCount, int chunkCount, String errorMessage,
            Instant createdAt, Instant updatedAt) {
        public static DocumentResponse from(Document d) {
            return new DocumentResponse(d.getId(), d.getWorkspaceId(), d.getProjectId(), d.getOriginalFilename(),
                    d.getFileType(), d.getSizeBytes(), d.getStatus(), d.getPageCount(), d.getChunkCount(),
                    d.getErrorMessage(), d.getCreatedAt(), d.getUpdatedAt());
        }
    }

    private final DocumentService service;

    public DocumentController(DocumentService service) {
        this.service = service;
    }

    @PostMapping(path = "/projects/{projectId}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a PDF, DOCX, TXT or Markdown file; processing starts asynchronously")
    public ResponseEntity<DocumentResponse> upload(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID projectId,
            @RequestPart("file") MultipartFile file) {
        // Re-read after commit so the response shows the status set by the processing module (QUEUED).
        Document doc = service.get(CurrentUser.id(jwt), service.upload(CurrentUser.id(jwt), projectId, file).getId());
        return ResponseEntity.created(URI.create("/api/v1/documents/" + doc.getId())).body(DocumentResponse.from(doc));
    }

    @GetMapping("/projects/{projectId}/documents")
    public PageResponse<DocumentResponse> list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID projectId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.of(service.list(CurrentUser.id(jwt), projectId, page, size), DocumentResponse::from);
    }

    @GetMapping("/documents/{documentId}")
    public DocumentResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID documentId) {
        return DocumentResponse.from(service.get(CurrentUser.id(jwt), documentId));
    }

    @GetMapping("/documents/{documentId}/content")
    @Operation(summary = "Download the original file")
    public ResponseEntity<InputStreamResource> download(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID documentId)
            throws IOException {
        Document doc = service.get(CurrentUser.id(jwt), documentId);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(doc.getOriginalFilename(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.parseMediaType(doc.getContentType()))
                .contentLength(doc.getSizeBytes())
                .body(new InputStreamResource(service.openContent(doc)));
    }

    @DeleteMapping("/documents/{documentId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID documentId) {
        service.delete(CurrentUser.id(jwt), documentId);
        return ResponseEntity.noContent().build();
    }
}
