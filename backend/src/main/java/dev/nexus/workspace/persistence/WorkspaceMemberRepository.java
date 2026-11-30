/*
 * Data access for memberships. findRole is the single query behind every authorization decision in Nexus
 * (see WorkspaceAccess). It hits the primary-key index on (workspace_id, user_id), so it is cheap.
 */
package dev.nexus.workspace.persistence;

import dev.nexus.workspace.domain.WorkspaceMember;
import dev.nexus.workspace.domain.WorkspaceRole;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface WorkspaceMemberRepository extends JpaRepository<WorkspaceMember, WorkspaceMember.Key> {

    @Query("select m.role from WorkspaceMember m where m.workspaceId = :workspaceId and m.userId = :userId")
    Optional<WorkspaceRole> findRole(UUID workspaceId, UUID userId);

    @Query("select m.workspaceId from WorkspaceMember m where m.userId = :userId")
    List<UUID> findWorkspaceIds(UUID userId);
}
