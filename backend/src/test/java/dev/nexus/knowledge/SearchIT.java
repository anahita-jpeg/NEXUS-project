/*
 * Phase 9 gate (backend part): search authorization holds even if the vector store misbehaves.
 *
 * The AI service is mocked to return hits that it should never return: a chunk from ANOTHER user's workspace (as if
 * the Qdrant filter had a bug) and a chunk id that no longer exists (a stale vector). The PostgreSQL re-check must
 * drop both. The live stack is covered separately by scripts/e2e_live.py.
 */
package dev.nexus.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.nexus.knowledge.application.AiServiceClient;
import dev.nexus.knowledge.application.AiServiceClient.SearchHit;
import dev.nexus.knowledge.application.AiServiceException;
import dev.nexus.knowledge.domain.DocumentChunk;
import dev.nexus.support.IntegrationTest;
import dev.nexus.support.TestApi;
import dev.nexus.support.TestApi.Session;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class SearchIT extends IntegrationTest {

    @MockitoBean
    AiServiceClient ai;

    @Autowired
    JdbcTemplate jdbc;

    private record Space(Session user, UUID workspace, UUID project, UUID document, UUID chunk) {
    }

    /** A user with one workspace/project/document and one stored chunk, inserted directly (no pipeline needed). */
    private Space space(String text) {
        Session s = api().newUser();
        UUID ws = UUID.fromString(api().post("/api/v1/workspaces", Map.of("name", "S"), s.token()).json().get("id").asString());
        UUID proj = UUID.fromString(api().post("/api/v1/workspaces/" + ws + "/projects", Map.of("name", "P"), s.token())
                .json().get("id").asString());
        UUID doc = UUID.fromString(api().upload("/api/v1/projects/" + proj + "/documents", "notes.txt",
                (text + UUID.randomUUID()).getBytes(), "text/plain", s.token()).json().get("id").asString());
        UUID chunk = DocumentChunk.idFor(doc, 0);
        jdbc.update("""
                insert into document_chunks (id, document_id, workspace_id, project_id, chunk_index, text, page_number,
                                             section, start_offset, end_offset)
                values (?, ?, ?, ?, 0, ?, 3, 'Intro', 0, ?)
                """, chunk, doc, ws, proj, text, text.length());
        return new Space(s, ws, proj, doc, chunk);
    }

    private static SearchHit hit(Space s, double score) {
        return new SearchHit(s.chunk(), s.document(), s.project(), s.workspace(), score);
    }

    @Test
    void resultsComeFromPostgresAndOnlyTheCallersWorkspaceSurvives() {
        Space alice = space("Alice's revenue grew by 12 percent.");
        Space bob = space("Bob's secret salary data.");
        SearchHit stale = new SearchHit(UUID.randomUUID(), UUID.randomUUID(), alice.project(), alice.workspace(), 0.9);
        // The mocked vector store "leaks" Bob's chunk and a stale id into Alice's results.
        when(ai.search(anyString(), any(), any(), anyInt(), anyDouble()))
                .thenReturn(new AiServiceClient.SearchResult("m", List.of(hit(bob, 0.95), stale, hit(alice, 0.80))));

        TestApi.Response res = api().post("/api/v1/workspaces/" + alice.workspace() + "/search",
                Map.of("query", "revenue"), alice.user().token());

        assertThat(res.status()).isEqualTo(200);
        assertThat(res.json().get("results").size()).isEqualTo(1);
        var only = res.json().get("results").get(0);
        assertThat(only.get("chunkId").asString()).isEqualTo(alice.chunk().toString());
        assertThat(only.get("text").asString()).isEqualTo("Alice's revenue grew by 12 percent.");   // PostgreSQL copy
        assertThat(only.get("page").asInt()).isEqualTo(3);
        assertThat(only.get("filename").asString()).isEqualTo("notes.txt");
        assertThat(res.raw()).doesNotContain("secret salary");
        // Only Alice's workspace id was sent to the vector store as the mandatory filter.
        verify(ai).search(eq("revenue"), eq(List.of(alice.workspace())), any(), anyInt(), anyDouble());
    }

    @Test
    void nonMembersCannotSearchAndForeignProjectFiltersAreRejected() {
        Space alice = space("Alice text.");
        Space bob = space("Bob text.");

        assertThat(api().post("/api/v1/workspaces/" + alice.workspace() + "/search", Map.of("query", "x"),
                bob.user().token()).status()).isEqualTo(404);
        assertThat(api().post("/api/v1/workspaces/" + alice.workspace() + "/search",
                Map.of("query", "x", "projectIds", List.of(bob.project().toString())), alice.user().token()).status())
                .isEqualTo(404);
        assertThat(api().post("/api/v1/workspaces/" + alice.workspace() + "/search", Map.of("query", ""),
                alice.user().token()).status()).isEqualTo(400);
    }

    @Test
    void deletedDocumentsDisappearFromResultsEvenIfTheirVectorsRemain() {
        Space alice = space("Temporary note.");
        when(ai.search(anyString(), any(), any(), anyInt(), anyDouble()))
                .thenReturn(new AiServiceClient.SearchResult("m", List.of(hit(alice, 0.9))));
        api().delete("/api/v1/documents/" + alice.document(), alice.user().token());

        TestApi.Response res = api().post("/api/v1/workspaces/" + alice.workspace() + "/search",
                Map.of("query", "note"), alice.user().token());
        assertThat(res.json().get("results").size()).isZero();
    }

    @Test
    void searchIsRateLimitedPerUserWithRetryAfter() {
        Space alice = space("Some text.");
        when(ai.search(anyString(), any(), any(), anyInt(), anyDouble()))
                .thenReturn(new AiServiceClient.SearchResult("m", List.of()));
        String path = "/api/v1/workspaces/" + alice.workspace() + "/search";
        for (int i = 0; i < 60; i++) {
            assertThat(api().post(path, Map.of("query", "q" + i), alice.user().token()).status()).isEqualTo(200);
        }
        TestApi.Response limited = api().post(path, Map.of("query", "one too many"), alice.user().token());
        assertThat(limited.status()).isEqualTo(429);
        assertThat(limited.headers().getFirst("Retry-After")).isNotBlank();
        // another user is unaffected
        Space bob = space("Bob text.");
        assertThat(api().post("/api/v1/workspaces/" + bob.workspace() + "/search", Map.of("query", "x"),
                bob.user().token()).status()).isEqualTo(200);
    }

    @Test
    void aiServiceOutageIsA503NotA500() {
        Space alice = space("Some text.");
        when(ai.search(anyString(), any(), any(), anyInt(), anyDouble()))
                .thenThrow(new AiServiceException("down", "UNREACHABLE", false, null));

        TestApi.Response res = api().post("/api/v1/workspaces/" + alice.workspace() + "/search",
                Map.of("query", "text"), alice.user().token());
        assertThat(res.status()).isEqualTo(503);
        assertThat(res.json().get("detail").asString()).contains("temporarily unavailable");
    }
}
