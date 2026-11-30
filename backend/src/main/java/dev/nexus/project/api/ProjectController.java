/*
 * REST API for projects. Collection routes are nested under the workspace (create, list), and item routes use the
 * project id directly. The workspace is derived from the project, so the client cannot mismatch the two.
 */
package dev.nexus.project.api;

import dev.nexus.platform.security.CurrentUser;
import dev.nexus.platform.web.PageResponse;
import dev.nexus.project.application.ProjectService;
import dev.nexus.project.domain.Project;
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
@RequestMapping("/api/v1")
@Tag(name = "Projects")
public class ProjectController {

    public record ProjectRequest(@NotBlank @Size(max = 100) String name, @Size(max = 1000) String description) {
    }

    public record ProjectResponse(UUID id, UUID workspaceId, String name, String description, Instant createdAt,
            Instant updatedAt) {
        static ProjectResponse from(Project p) {
            return new ProjectResponse(p.getId(), p.getWorkspaceId(), p.getName(), p.getDescription(), p.getCreatedAt(),
                    p.getUpdatedAt());
        }
    }

    private final ProjectService service;

    public ProjectController(ProjectService service) {
        this.service = service;
    }

    @PostMapping("/workspaces/{workspaceId}/projects")
    public ResponseEntity<ProjectResponse> create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspaceId,
            @Valid @RequestBody ProjectRequest req) {
        var created = ProjectResponse.from(service.create(CurrentUser.id(jwt), workspaceId, req.name(), req.description()));
        return ResponseEntity.created(URI.create("/api/v1/projects/" + created.id())).body(created);
    }

    @GetMapping("/workspaces/{workspaceId}/projects")
    public PageResponse<ProjectResponse> list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.of(service.list(CurrentUser.id(jwt), workspaceId, page, size), ProjectResponse::from);
    }

    @GetMapping("/projects/{projectId}")
    public ProjectResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID projectId) {
        return ProjectResponse.from(service.get(CurrentUser.id(jwt), projectId));
    }

    @PatchMapping("/projects/{projectId}")
    public ProjectResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID projectId,
            @Valid @RequestBody ProjectRequest req) {
        return ProjectResponse.from(service.update(CurrentUser.id(jwt), projectId, req.name(), req.description()));
    }

    @DeleteMapping("/projects/{projectId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID projectId) {
        service.delete(CurrentUser.id(jwt), projectId);
        return ResponseEntity.noContent().build();
    }
}
