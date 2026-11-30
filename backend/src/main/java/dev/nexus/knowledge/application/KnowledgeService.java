/*
 * Semantic search over a workspace, and the retrieval step that RAG (conversation module) builds on.
 *
 * Authorization happens on BOTH sides of the vector store:
 *   before: WorkspaceAccess.require(...) and project-ownership checks; only the authorized workspace id (and
 *           projects verified to belong to it) are sent to the AI service, which filters Qdrant by them.
 *   after:  every returned chunk id is re-loaded from PostgreSQL through findAuthorized(ids, workspaceId).
 *           Deleted documents, stale vectors, or (in case of a filter bug) another workspace's chunks never
 *           make it through. The text returned is the PostgreSQL copy, never data from the vector store.
 */
package dev.nexus.knowledge.application;

import dev.nexus.document.domain.Document;
import dev.nexus.document.persistence.DocumentRepository;
import dev.nexus.knowledge.domain.DocumentChunk;
import dev.nexus.knowledge.persistence.DocumentChunkRepository;
import dev.nexus.platform.web.ApiException;
import dev.nexus.project.domain.Project;
import dev.nexus.project.persistence.ProjectRepository;
import dev.nexus.workspace.application.WorkspaceAccess;
import dev.nexus.workspace.domain.WorkspaceRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class KnowledgeService {

    /** One authorized search result, with everything needed to display and cite it. */
    public record Passage(UUID chunkId, UUID documentId, UUID projectId, String filename, int chunkIndex,
            Integer page, String section, String text, double score) {

        /** Human-readable source label used in prompts and citations, e.g. "report.pdf, page 3, Results". */
        public String sourceLabel() {
            StringBuilder s = new StringBuilder(filename);
            if (page != null) {
                s.append(", page ").append(page);
            }
            if (section != null && !section.isBlank()) {
                s.append(", ").append(section);
            }
            return s.toString();
        }
    }

    private final AiServiceClient ai;
    private final DocumentChunkRepository chunks;
    private final DocumentRepository documents;
    private final ProjectRepository projects;
    private final WorkspaceAccess access;
    private final AiServiceProperties props;

    public KnowledgeService(AiServiceClient ai, DocumentChunkRepository chunks, DocumentRepository documents,
            ProjectRepository projects, WorkspaceAccess access, AiServiceProperties props) {
        this.ai = ai;
        this.chunks = chunks;
        this.documents = documents;
        this.projects = projects;
        this.access = access;
        this.props = props;
    }

    @Transactional(readOnly = true)
    public List<Passage> search(UUID userId, UUID workspaceId, String query, List<UUID> projectIds, int limit) {
        access.require(workspaceId, userId, WorkspaceRole.VIEWER);
        return retrieve(workspaceId, query, verifiedProjects(workspaceId, projectIds), limit, props.searchMinScore());
    }

    /**
     * Retrieval for an already-authorized caller (the conversation module calls this after its own checks).
     * Network call first, then the PostgreSQL re-check; it does not need a transaction of its own.
     */
    public List<Passage> retrieve(UUID workspaceId, String query, List<UUID> projectIds, int limit, double minScore) {
        AiServiceClient.SearchResult result;
        try {
            result = ai.search(query, List.of(workspaceId), projectIds, limit, minScore);
        } catch (AiServiceException e) {
            throw e.isPermanent()
                    ? new ApiException(HttpStatus.BAD_GATEWAY, "Bad Gateway", "Search failed: " + e.getMessage())
                    : new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Service Unavailable",
                            "Search is temporarily unavailable. Please try again shortly.");
        }
        List<UUID> ids = result.hits().stream().map(AiServiceClient.SearchHit::chunkId).toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<UUID, DocumentChunk> authorized = chunks.findAuthorized(ids, workspaceId).stream()
                .collect(Collectors.toMap(DocumentChunk::getId, Function.identity()));
        Map<UUID, Document> docs = documents.findByIdIn(authorized.values().stream().map(DocumentChunk::getDocumentId)
                .collect(Collectors.toSet())).stream().collect(Collectors.toMap(Document::getId, Function.identity()));

        List<Passage> passages = new ArrayList<>();
        for (AiServiceClient.SearchHit hit : result.hits()) {   // keep the similarity order from the vector store
            DocumentChunk c = authorized.get(hit.chunkId());
            Document d = c == null ? null : docs.get(c.getDocumentId());
            if (c != null && d != null) {
                passages.add(new Passage(c.getId(), d.getId(), d.getProjectId(), d.getOriginalFilename(),
                        c.getChunkIndex(), c.getPageNumber(), c.getSection(), c.getText(), hit.score()));
            }
        }
        return passages;
    }

    /** Projects given by the client must exist AND belong to this workspace; otherwise 404 (no probing). */
    @Transactional(readOnly = true)
    public List<UUID> verifiedProjects(UUID workspaceId, List<UUID> projectIds) {
        if (projectIds == null || projectIds.isEmpty()) {
            return List.of();
        }
        List<Project> found = projects.findAllById(projectIds);
        if (found.size() != projectIds.stream().distinct().count()
                || found.stream().anyMatch(p -> !p.getWorkspaceId().equals(workspaceId))) {
            throw ApiException.notFound("Project");
        }
        return found.stream().map(Project::getId).toList();
    }
}
