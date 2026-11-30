/*
 * THE authorization choke point of Nexus. Every operation on a workspace or anything inside it (projects,
 * documents, chunks, search, conversations) calls require(...) first. Having one place for this logic means one
 * place to review, test and fix.
 *
 *   - not a member        → 404 Not Found. We do not even confirm the workspace exists, so ids cannot be probed.
 *   - member, role too low → 403 Forbidden. The user may know the workspace, but cannot do this action.
 *
 * Other modules depend on this class (allowed direction: project/document/... → workspace), never the reverse.
 */
package dev.nexus.workspace.application;

import dev.nexus.platform.web.ApiException;
import dev.nexus.workspace.domain.WorkspaceRole;
import dev.nexus.workspace.persistence.WorkspaceMemberRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkspaceAccess {

    private final WorkspaceMemberRepository members;

    public WorkspaceAccess(WorkspaceMemberRepository members) {
        this.members = members;
    }

    @Transactional(readOnly = true)
    public WorkspaceRole require(UUID workspaceId, UUID userId, WorkspaceRole minimum) {
        WorkspaceRole role = members.findRole(workspaceId, userId)
                .orElseThrow(() -> ApiException.notFound("Workspace"));
        if (!role.atLeast(minimum)) {
            throw ApiException.forbidden("This action requires the " + minimum + " role in the workspace");
        }
        return role;
    }

    /** Workspaces the user can read. Used to build mandatory filters for search (Phase 9). */
    @Transactional(readOnly = true)
    public List<UUID> readableWorkspaceIds(UUID userId) {
        return members.findWorkspaceIds(userId);
    }
}
