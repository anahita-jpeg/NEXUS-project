/*
 * Workspace use cases: create, list, view, update, delete. Every method takes the caller's user id (from the JWT)
 * and checks access via WorkspaceAccess before touching data.
 *
 * Deletion publishes WorkspaceDeletionRequested BEFORE deleting, inside the same transaction. Modules that keep
 * data outside PostgreSQL (uploaded files, vectors) listen for it and schedule their cleanup. The workspace
 * module therefore needs no knowledge of documents, which keeps the module dependency direction intact.
 */
package dev.nexus.workspace.application;

import dev.nexus.platform.web.ApiException;
import dev.nexus.workspace.domain.Workspace;
import dev.nexus.workspace.domain.WorkspaceMember;
import dev.nexus.workspace.domain.WorkspaceRole;
import dev.nexus.workspace.persistence.WorkspaceMemberRepository;
import dev.nexus.workspace.persistence.WorkspaceRepository;
import dev.nexus.workspace.persistence.WorkspaceWithRole;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkspaceService {

    /** Published inside the deleting transaction, before the rows (and their cascades) are removed. */
    public record WorkspaceDeletionRequested(UUID workspaceId) {
    }

    private final WorkspaceRepository workspaces;
    private final WorkspaceMemberRepository members;
    private final WorkspaceAccess access;
    private final ApplicationEventPublisher events;

    public WorkspaceService(WorkspaceRepository workspaces, WorkspaceMemberRepository members, WorkspaceAccess access,
            ApplicationEventPublisher events) {
        this.workspaces = workspaces;
        this.members = members;
        this.access = access;
        this.events = events;
    }

    /** Creates the workspace and makes the creator its OWNER in one transaction: never a workspace without an owner. */
    @Transactional
    public WorkspaceWithRole create(UUID userId, String name, String description) {
        Workspace ws = workspaces.saveAndFlush(new Workspace(name.trim(), blankToNull(description), userId));
        members.save(new WorkspaceMember(ws.getId(), userId, WorkspaceRole.OWNER));
        return view(ws, WorkspaceRole.OWNER);
    }

    @Transactional(readOnly = true)
    public Page<WorkspaceWithRole> list(UUID userId, int page, int size) {
        return workspaces.findForMember(userId, PageRequest.of(page, size));
    }

    @Transactional(readOnly = true)
    public WorkspaceWithRole get(UUID userId, UUID workspaceId) {
        WorkspaceRole role = access.require(workspaceId, userId, WorkspaceRole.VIEWER);
        return view(load(workspaceId), role);
    }

    @Transactional
    public WorkspaceWithRole update(UUID userId, UUID workspaceId, String name, String description) {
        WorkspaceRole role = access.require(workspaceId, userId, WorkspaceRole.EDITOR);
        Workspace ws = load(workspaceId);
        ws.update(name.trim(), blankToNull(description));
        workspaces.flush();   // so updatedAt in the response reflects this change
        return view(ws, role);
    }

    @Transactional
    public void delete(UUID userId, UUID workspaceId) {
        access.require(workspaceId, userId, WorkspaceRole.OWNER);
        events.publishEvent(new WorkspaceDeletionRequested(workspaceId));
        workspaces.deleteById(workspaceId);   // FK cascades remove members, projects, documents, chunks, ...
    }

    private Workspace load(UUID workspaceId) {
        return workspaces.findById(workspaceId).orElseThrow(() -> ApiException.notFound("Workspace"));
    }

    private static WorkspaceWithRole view(Workspace ws, WorkspaceRole role) {
        return new WorkspaceWithRole(ws.getId(), ws.getName(), ws.getDescription(), role, ws.getCreatedAt(), ws.getUpdatedAt());
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
