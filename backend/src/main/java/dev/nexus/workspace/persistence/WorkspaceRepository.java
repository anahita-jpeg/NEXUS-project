/*
 * Data access for workspaces. The list query JOINs memberships, so a user only ever sees workspaces they belong
 * to: the authorization filter is part of the SQL, not a check applied after loading everything.
 */
package dev.nexus.workspace.persistence;

import dev.nexus.workspace.domain.Workspace;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface WorkspaceRepository extends JpaRepository<Workspace, UUID> {

    @Query(value = """
            select new dev.nexus.workspace.persistence.WorkspaceWithRole(
                   w.id, w.name, w.description, m.role, w.createdAt, w.updatedAt)
            from Workspace w join WorkspaceMember m on m.workspaceId = w.id
            where m.userId = :userId
            order by w.updatedAt desc
            """,
            countQuery = "select count(m) from WorkspaceMember m where m.userId = :userId")
    Page<WorkspaceWithRole> findForMember(UUID userId, Pageable pageable);
}
