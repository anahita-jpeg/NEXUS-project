/*
 * REST API for semantic search: POST /api/v1/workspaces/{workspaceId}/search.
 * POST (not GET) because queries can be long and should not end up in URLs, browser history or access logs.
 */
package dev.nexus.knowledge.api;

import dev.nexus.knowledge.application.KnowledgeService;
import dev.nexus.knowledge.application.KnowledgeService.Passage;
import dev.nexus.platform.security.CurrentUser;
import dev.nexus.platform.web.RateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/search")
@Tag(name = "Search")
public class SearchController {

    public record SearchRequest(@NotBlank @Size(max = 1000) String query, @Size(max = 50) List<UUID> projectIds,
            @Min(1) @Max(20) Integer limit) {
    }

    public record SearchResult(UUID chunkId, UUID documentId, UUID projectId, String filename, int chunkIndex,
            Integer page, String section, String text, double score) {
        static SearchResult from(Passage p) {
            return new SearchResult(p.chunkId(), p.documentId(), p.projectId(), p.filename(), p.chunkIndex(), p.page(),
                    p.section(), p.text(), Math.round(p.score() * 1000) / 1000.0);
        }
    }

    public record SearchResponse(String query, List<SearchResult> results) {
    }

    private final KnowledgeService knowledge;
    private final RateLimiter rateLimiter;

    public SearchController(KnowledgeService knowledge, RateLimiter rateLimiter) {
        this.knowledge = knowledge;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping
    @Operation(summary = "Semantic search across the workspace's processed documents")
    public SearchResponse search(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspaceId,
            @Valid @RequestBody SearchRequest req) {
        rateLimiter.check(CurrentUser.id(jwt), RateLimiter.Action.SEARCH);
        int limit = req.limit() == null ? 8 : req.limit();
        List<SearchResult> results = knowledge.search(CurrentUser.id(jwt), workspaceId, req.query(), req.projectIds(), limit)
                .stream().map(SearchResult::from).toList();
        return new SearchResponse(req.query(), results);
    }
}
