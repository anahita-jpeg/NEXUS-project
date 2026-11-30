/*
 * Data access for chunks. findAuthorized() is the PostgreSQL half of search authorization: given ids returned by
 * Qdrant, it returns only chunks that still exist AND belong to the given workspace. Anything else (a deleted
 * document, a stale vector, a vector from another workspace) is silently dropped.
 */
package dev.nexus.knowledge.persistence;

import dev.nexus.knowledge.domain.DocumentChunk;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface DocumentChunkRepository extends JpaRepository<DocumentChunk, UUID> {

    @Modifying
    @Query("delete from DocumentChunk c where c.documentId = :documentId")
    int deleteByDocumentId(UUID documentId);

    @Query("""
            select c from DocumentChunk c
            where c.id in :ids and c.workspaceId = :workspaceId
              and exists (select d.id from Document d where d.id = c.documentId and d.workspaceId = :workspaceId)
            """)
    List<DocumentChunk> findAuthorized(Collection<UUID> ids, UUID workspaceId);

    List<DocumentChunk> findByDocumentIdOrderByChunkIndex(UUID documentId, Pageable pageable);

    long countByDocumentId(UUID documentId);
}
