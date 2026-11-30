/*
 * Project use cases. For operations addressed by project id (GET/PATCH/DELETE /projects/{id}), the project is
 * loaded first to find its workspace, and then workspace access is checked. A project in someone else's
 * workspace therefore produces the same 404 as a project that does not exist.
 *
 * requireProject() is also the entry point that the document, search and conversation modules use to authorize
 * project-scoped work.
 */
package dev.nexus.project.application;

import dev.nexus.platform.web.ApiException;
import dev.nexus.project.domain.Project;
import dev.nexus.project.persistence.ProjectRepository;
import dev.nexus.workspace.application.WorkspaceAccess;
import dev.nexus.workspace.domain.WorkspaceRole;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {

    /** Published before a project is deleted, so the document module can clean up files and vectors. */
    public record ProjectDeletionRequested(UUID projectId) {
    }

    private static final UUID NO_ID = new UUID(0, 0);

    private final ProjectRepository projects;
    private final WorkspaceAccess access;
    private final ApplicationEventPublisher events;

    public ProjectService(ProjectRepository projects, WorkspaceAccess access, ApplicationEventPublisher events) {
        this.projects = projects;
        this.access = access;
        this.events = events;
    }

    @Transactional
    public Project create(UUID userId, UUID workspaceId, String name, String description) {
        access.require(workspaceId, userId, WorkspaceRole.EDITOR);
        if (projects.nameTaken(workspaceId, name.trim(), NO_ID)) {
            throw ApiException.conflict("A project with this name already exists in the workspace");
        }
        return projects.saveAndFlush(new Project(workspaceId, name.trim(), blankToNull(description)));
    }

    @Transactional(readOnly = true)
    public Page<Project> list(UUID userId, UUID workspaceId, int page, int size) {
        access.require(workspaceId, userId, WorkspaceRole.VIEWER);
        return projects.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId, PageRequest.of(page, size));
    }

    @Transactional(readOnly = true)
    public Project get(UUID userId, UUID projectId) {
        return requireProject(userId, projectId, WorkspaceRole.VIEWER);
    }

    @Transactional
    public Project update(UUID userId, UUID projectId, String name, String description) {
        Project project = requireProject(userId, projectId, WorkspaceRole.EDITOR);
        if (projects.nameTaken(project.getWorkspaceId(), name.trim(), projectId)) {
            throw ApiException.conflict("A project with this name already exists in the workspace");
        }
        project.update(name.trim(), blankToNull(description));
        projects.flush();
        return project;
    }

    @Transactional
    public void delete(UUID userId, UUID projectId) {
        requireProject(userId, projectId, WorkspaceRole.EDITOR);
        events.publishEvent(new ProjectDeletionRequested(projectId));
        projects.deleteById(projectId);
    }

    /** Loads a project and checks the caller's role in its workspace; 404 if missing or not accessible. */
    @Transactional(readOnly = true)
    public Project requireProject(UUID userId, UUID projectId, WorkspaceRole minimum) {
        Project project = projects.findById(projectId).orElseThrow(() -> ApiException.notFound("Project"));
        access.require(project.getWorkspaceId(), userId, minimum);
        return project;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
