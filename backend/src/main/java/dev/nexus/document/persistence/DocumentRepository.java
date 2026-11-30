/*
 * Data access for document metadata.
 */
package dev.nexus.document.persistence;

import dev.nexus.document.domain.Document;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface DocumentRepository extends JpaRepository<Document, UUID> {

    Page<Document> findByProjectIdOrderByCreatedAtDesc(UUID projectId, Pageable pageable);

    Optional<Document> findByProjectIdAndSha256(UUID projectId, String sha256);

    @Query("select d.storageKey from Document d where d.workspaceId = :workspaceId")
    List<String> findStorageKeysByWorkspace(UUID workspaceId);

    @Query("select d.storageKey from Document d where d.projectId = :projectId")
    List<String> findStorageKeysByProject(UUID projectId);

    @Query("select d.id from Document d where d.workspaceId = :workspaceId")
    List<UUID> findIdsByWorkspace(UUID workspaceId);

    @Query("select d.id from Document d where d.projectId = :projectId")
    List<UUID> findIdsByProject(UUID projectId);

    List<Document> findByIdIn(Collection<UUID> ids);
}
