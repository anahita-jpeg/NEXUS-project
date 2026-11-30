/*
 * Read-side access to jobs for the status/monitoring API.
 */
package dev.nexus.processing.persistence;

import dev.nexus.processing.domain.ProcessingJob;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProcessingJobRepository extends JpaRepository<ProcessingJob, UUID> {

    List<ProcessingJob> findByDocumentIdOrderByCreatedAtDesc(UUID documentId);

    @Query("""
            select j from ProcessingJob j where j.documentId in
              (select d.id from Document d where d.workspaceId = :workspaceId)
            order by j.createdAt desc
            """)
    Page<ProcessingJob> findByWorkspace(UUID workspaceId, Pageable pageable);

    @Query("""
            select j from ProcessingJob j where j.state = :state and j.documentId in
              (select d.id from Document d where d.workspaceId = :workspaceId)
            order by j.createdAt desc
            """)
    Page<ProcessingJob> findByWorkspaceAndState(UUID workspaceId, ProcessingJob.State state, Pageable pageable);
}
