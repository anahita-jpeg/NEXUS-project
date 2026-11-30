/*
 * Phase 10 gate (backend part). The AI service is scripted so the tests can inject exactly the failures that matter:
 * a vector store that leaks another workspace's chunk, an answer that invents a citation, an AI outage.
 * The real end-to-end flow (real retrieval + real answer provider) is covered by scripts/e2e_live.py.
 */
package dev.nexus.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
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
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

class ConversationIT extends IntegrationTest {

    @MockitoBean
    AiServiceClient ai;

    @Autowired
    JdbcTemplate jdbc;

    private record Space(Session user, UUID workspace, UUID project, UUID document, UUID chunk) {
    }

    private Space space(String filename, String text) {
        Session s = api().newUser();
        UUID ws = UUID.fromString(api().post("/api/v1/workspaces", Map.of("name", "W"), s.token()).json().get("id").asString());
        UUID proj = UUID.fromString(api().post("/api/v1/workspaces/" + ws + "/projects", Map.of("name", "P"), s.token())
                .json().get("id").asString());
        UUID doc = UUID.fromString(api().upload("/api/v1/projects/" + proj + "/documents", filename,
                (text + " " + UUID.randomUUID()).getBytes(), "text/plain", s.token()).json().get("id").asString());
        UUID chunk = DocumentChunk.idFor(doc, 0);
        jdbc.update("""
                insert into document_chunks (id, document_id, workspace_id, project_id, chunk_index, text, page_number,
                                             section, start_offset, end_offset)
                values (?, ?, ?, ?, 0, ?, 2, 'Finance', 0, ?)
                """, chunk, doc, ws, proj, text, text.length());
        return new Space(s, ws, proj, doc, chunk);
    }

    private String conversation(Space s, Map<String, Object> body) {
        TestApi.Response r = api().post("/api/v1/workspaces/" + s.workspace() + "/conversations", body, s.user().token());
        assertThat(r.status()).isEqualTo(201);
        return r.json().get("id").asString();
    }

    private TestApi.Response ask(Space s, String conversationId, String question) {
        return api().post("/api/v1/conversations/" + conversationId + "/messages", Map.of("content", question), s.user().token());
    }

    private void retrievalReturns(SearchHit... hits) {
        when(ai.search(anyString(), any(), any(), anyInt(), anyDouble()))
                .thenReturn(new AiServiceClient.SearchResult("m", List.of(hits)));
    }

    private static SearchHit hit(Space s, double score) {
        return new SearchHit(s.chunk(), s.document(), s.project(), s.workspace(), score);
    }

    @Test
    @SuppressWarnings("unchecked")
    void answerIsGroundedOnlyInAuthorizedPassagesAndInventedCitationsAreDropped() {
        Space alice = space("report.txt", "Revenue grew by 12 percent in 2025.");
        Space bob = space("salaries.txt", "Bob's confidential salary is 999.");
        retrievalReturns(hit(bob, 0.97), hit(alice, 0.81));   // the vector store "leaks" Bob's chunk
        when(ai.answer(anyString(), anyList(), anyList()))
                .thenReturn(new AiServiceClient.Answer("Revenue grew by 12 percent [1]. Also see [2].", List.of(1, 2),
                        true, "scripted", "scripted-model"));
        String conv = conversation(alice, Map.of());

        TestApi.Response res = ask(alice, conv, "How much did revenue grow?");

        assertThat(res.status()).isEqualTo(201);
        JsonNode answer = res.json().get("answer");
        assertThat(answer.get("grounded").asBoolean()).isTrue();
        assertThat(answer.get("citations").size()).isEqualTo(1);   // [2] referred to no supplied passage
        JsonNode citation = answer.get("citations").get(0);
        assertThat(citation.get("documentName").asString()).isEqualTo("report.txt");
        assertThat(citation.get("page").asInt()).isEqualTo(2);
        assertThat(citation.get("chunkId").asString()).isEqualTo(alice.chunk().toString());

        // What reached the answer model: exactly one passage, Alice's PostgreSQL text, numbered [1], with a source label.
        ArgumentCaptor<List<AiServiceClient.AnswerContext>> contexts = ArgumentCaptor.forClass(List.class);
        verify(ai).answer(eq("How much did revenue grow?"), contexts.capture(), anyList());
        assertThat(contexts.getValue()).hasSize(1);
        assertThat(contexts.getValue().get(0).ref()).isEqualTo(1);
        assertThat(contexts.getValue().get(0).text()).isEqualTo("Revenue grew by 12 percent in 2025.");
        assertThat(contexts.getValue().get(0).source()).isEqualTo("report.txt, page 2, Finance");
        assertThat(res.raw()).doesNotContain("confidential");

        TestApi.Response detail = api().get("/api/v1/conversations/" + conv, alice.user().token());
        assertThat(detail.json().get("messages").size()).isEqualTo(2);
        assertThat(detail.json().get("conversation").get("title").asString()).isEqualTo("How much did revenue grow?");
    }

    @Test
    void insufficientEvidenceIsStoredAsUngroundedWithoutCitations() {
        Space alice = space("notes.txt", "Unrelated text.");
        retrievalReturns();
        when(ai.answer(anyString(), anyList(), anyList())).thenReturn(new AiServiceClient.Answer(
                "I could not find information about this in your documents.", List.of(), false, "extractive", "x"));
        String conv = conversation(alice, Map.of("title", "Q"));

        JsonNode answer = ask(alice, conv, "What is the capital of Mars?").json().get("answer");
        assertThat(answer.get("grounded").asBoolean()).isFalse();
        assertThat(answer.get("citations").size()).isZero();
    }

    @Test
    void aiOutageReturns503AndPersistsNothing() {
        Space alice = space("a.txt", "Some text.");
        retrievalReturns(hit(alice, 0.8));
        when(ai.answer(anyString(), anyList(), anyList())).thenThrow(new AiServiceException("down", "LLM_UNAVAILABLE", false, null));
        String conv = conversation(alice, Map.of());

        assertThat(ask(alice, conv, "Anything?").status()).isEqualTo(503);
        assertThat(api().get("/api/v1/conversations/" + conv, alice.user().token()).json().get("messages").size()).isZero();
    }

    @Test
    void conversationsArePrivate() {
        Space alice = space("a.txt", "Alice text.");
        Space bob = space("b.txt", "Bob text.");
        String conv = conversation(alice, Map.of("title", "Private"));
        conversation(bob, Map.of("title", "Bob's own"));

        assertThat(api().get("/api/v1/conversations/" + conv, bob.user().token()).status()).isEqualTo(404);
        assertThat(ask(bob, conv, "hello").status()).isEqualTo(404);
        assertThat(api().patch("/api/v1/conversations/" + conv, Map.of("title", "x"), bob.user().token()).status()).isEqualTo(404);
        assertThat(api().delete("/api/v1/conversations/" + conv, bob.user().token()).status()).isEqualTo(404);
        assertThat(api().get("/api/v1/workspaces/" + alice.workspace() + "/conversations", bob.user().token()).status()).isEqualTo(404);
        assertThat(api().post("/api/v1/workspaces/" + alice.workspace() + "/conversations", Map.of(), bob.user().token()).status()).isEqualTo(404);

        TestApi.Response list = api().get("/api/v1/workspaces/" + alice.workspace() + "/conversations", alice.user().token());
        assertThat(list.json().get("totalElements").asInt()).isEqualTo(1);
        assertThat(api().patch("/api/v1/conversations/" + conv, Map.of("title", "Renamed"), alice.user().token())
                .json().get("title").asString()).isEqualTo("Renamed");
        assertThat(api().delete("/api/v1/conversations/" + conv, alice.user().token()).status()).isEqualTo(204);
    }

    @Test
    void projectScopedConversationFiltersRetrievalAndRejectsForeignProjects() {
        Space alice = space("a.txt", "Alice text.");
        Space bob = space("b.txt", "Bob text.");
        assertThat(api().post("/api/v1/workspaces/" + alice.workspace() + "/conversations",
                Map.of("projectId", bob.project().toString()), alice.user().token()).status()).isEqualTo(404);

        retrievalReturns();
        when(ai.answer(anyString(), anyList(), anyList())).thenReturn(new AiServiceClient.Answer("none", List.of(), false, "e", "m"));
        String conv = conversation(alice, Map.of("projectId", alice.project().toString()));
        ask(alice, conv, "question");
        verify(ai).search(eq("question"), eq(List.of(alice.workspace())), eq(List.of(alice.project())), anyInt(), anyDouble());
    }

    @Test
    void citationsSurviveDeletionOfTheSourceDocumentAsSnapshots() {
        Space alice = space("old.txt", "Historic fact worth citing.");
        retrievalReturns(hit(alice, 0.9));
        when(ai.answer(anyString(), anyList(), anyList()))
                .thenReturn(new AiServiceClient.Answer("Fact [1].", List.of(1), true, "e", "m"));
        String conv = conversation(alice, Map.of());
        ask(alice, conv, "What is the fact?");

        api().delete("/api/v1/documents/" + alice.document(), alice.user().token());

        JsonNode citation = api().get("/api/v1/conversations/" + conv, alice.user().token())
                .json().get("messages").get(1).get("citations").get(0);
        assertThat(citation.get("documentName").asString()).isEqualTo("old.txt");
        assertThat(citation.get("snippet").asString()).isEqualTo("Historic fact worth citing.");
        assertThat(citation.get("documentId").isNull()).isTrue();
    }

    @Test
    void questionsAreValidated() {
        Space alice = space("a.txt", "x");
        String conv = conversation(alice, Map.of());
        assertThat(ask(alice, conv, "  ").status()).isEqualTo(400);
        assertThat(ask(alice, conv, "x".repeat(2001)).status()).isEqualTo(400);
    }
}
