/*
 * REST API for workspaces (/api/v1/workspaces). The user id always comes from the validated JWT, never from the
 * request, so a client cannot act as someone else by editing a request body.
 */
package dev.nexus.workspace.api;

import dev.nexus.platform.security.CurrentUser;
import dev.nexus.platform.web.PageResponse;
import dev.nexus.workspace.application.WorkspaceService;
import dev.nexus.workspace.domain.WorkspaceRole;
import dev.nexus.workspace.persistence.WorkspaceWithRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/workspaces")
@Tag(name = "Workspaces")
public class WorkspaceController {

    public record WorkspaceRequest(@NotBlank @Size(max = 100) String name, @Size(max = 1000) String description) {
    }

    public record WorkspaceResponse(UUID id, String name, String description, WorkspaceRole role, Instant createdAt,
            Instant updatedAt) {
        static WorkspaceResponse from(WorkspaceWithRole w) {
            return new WorkspaceResponse(w.id(), w.name(), w.description(), w.role(), w.createdAt(), w.updatedAt());
        }
    }

    private final WorkspaceService service;

    public WorkspaceController(WorkspaceService service) {
        this.service = service;
    }

    @PostMapping
    @Operation(summary = "Create a workspace; the caller becomes its OWNER")
    public ResponseEntity<WorkspaceResponse> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody WorkspaceRequest req) {
        var created = WorkspaceResponse.from(service.create(CurrentUser.id(jwt), req.name(), req.description()));
        return ResponseEntity.created(URI.create("/api/v1/workspaces/" + created.id())).body(created);
    }

    @GetMapping
    @Operation(summary = "List workspaces the caller is a member of (most recently updated first)")
    public PageResponse<WorkspaceResponse> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.of(service.list(CurrentUser.id(jwt), page, size), WorkspaceResponse::from);
    }

    @GetMapping("/{workspaceId}")
    public WorkspaceResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspaceId) {
        return WorkspaceResponse.from(service.get(CurrentUser.id(jwt), workspaceId));
    }

    @PatchMapping("/{workspaceId}")
    @Operation(summary = "Rename / re-describe a workspace (EDITOR or OWNER)")
    public WorkspaceResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspaceId,
            @Valid @RequestBody WorkspaceRequest req) {
        return WorkspaceResponse.from(service.update(CurrentUser.id(jwt), workspaceId, req.name(), req.description()));
    }

    @DeleteMapping("/{workspaceId}")
    @Operation(summary = "Delete a workspace and everything in it (OWNER only)")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspaceId) {
        service.delete(CurrentUser.id(jwt), workspaceId);
        return ResponseEntity.noContent().build();
    }
}
