/*
 * Data access for projects. Listing is always scoped to one workspace (served by ix_projects_workspace_created).
 */
package dev.nexus.project.persistence;

import dev.nexus.project.domain.Project;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProjectRepository extends JpaRepository<Project, UUID> {

    Page<Project> findByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId, Pageable pageable);

    @Query("select count(p) > 0 from Project p where p.workspaceId = :workspaceId and lower(p.name) = lower(:name) and p.id <> :excludeId")
    boolean nameTaken(UUID workspaceId, String name, UUID excludeId);
}
