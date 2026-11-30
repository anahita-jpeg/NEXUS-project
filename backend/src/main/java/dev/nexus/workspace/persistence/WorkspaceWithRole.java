/*
 * Read model for workspace listings: the workspace's columns plus the caller's role in it, filled directly by a
 * JPQL constructor expression (one query, no N+1 lookups of each membership).
 */
package dev.nexus.workspace.persistence;

import dev.nexus.workspace.domain.WorkspaceRole;
import java.time.Instant;
import java.util.UUID;

public record WorkspaceWithRole(UUID id, String name, String description, WorkspaceRole role, Instant createdAt,
        Instant updatedAt) {
}
