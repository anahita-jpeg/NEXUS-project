/*
 * Phase 5 gate: workspace and project CRUD, pagination and validation, and above all ISOLATION. User B must not
 * read, modify or delete anything of user A's, or even learn that it exists, just by changing ids in requests.
 */
package dev.nexus.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import dev.nexus.support.IntegrationTest;
import dev.nexus.support.TestApi;
import dev.nexus.support.TestApi.Session;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkspaceProjectIT extends IntegrationTest {

    private String createWorkspace(Session s, String name) {
        TestApi.Response res = api().post("/api/v1/workspaces", Map.of("name", name), s.token());
        assertThat(res.status()).isEqualTo(201);
        return res.json().get("id").asString();
    }

    private String createProject(Session s, String workspaceId, String name) {
        TestApi.Response res = api().post("/api/v1/workspaces/" + workspaceId + "/projects", Map.of("name", name), s.token());
        assertThat(res.status()).isEqualTo(201);
        return res.json().get("id").asString();
    }

    @Test
    void workspaceLifecycle() {
        Session a = api().newUser();
        String ws = createWorkspace(a, "Research");

        TestApi.Response got = api().get("/api/v1/workspaces/" + ws, a.token());
        assertThat(got.json().get("role").asString()).isEqualTo("OWNER");

        TestApi.Response renamed = api().patch("/api/v1/workspaces/" + ws, Map.of("name", "Research 2", "description", "notes"), a.token());
        assertThat(renamed.status()).isEqualTo(200);
        assertThat(renamed.json().get("name").asString()).isEqualTo("Research 2");

        assertThat(api().delete("/api/v1/workspaces/" + ws, a.token()).status()).isEqualTo(204);
        assertThat(api().get("/api/v1/workspaces/" + ws, a.token()).status()).isEqualTo(404);
    }

    @Test
    void listingIsPaginatedAndOnlyShowsOwnWorkspaces() {
        Session a = api().newUser();
        Session b = api().newUser();
        for (int i = 0; i < 3; i++) {
            createWorkspace(a, "A-" + i);
        }
        createWorkspace(b, "B-only");

        TestApi.Response page0 = api().get("/api/v1/workspaces?page=0&size=2", a.token());
        assertThat(page0.json().get("totalElements").asInt()).isEqualTo(3);
        assertThat(page0.json().get("content").size()).isEqualTo(2);
        assertThat(page0.json().get("totalPages").asInt()).isEqualTo(2);
        assertThat(page0.raw()).doesNotContain("B-only");

        assertThat(api().get("/api/v1/workspaces?size=1000", a.token()).status()).isEqualTo(400);
    }

    @Test
    void otherUsersCannotTouchAWorkspaceOrEvenSeeThatItExists() {
        Session a = api().newUser();
        Session b = api().newUser();
        String ws = createWorkspace(a, "Private");
        String randomId = UUID.randomUUID().toString();

        TestApi.Response foreign = api().get("/api/v1/workspaces/" + ws, b.token());
        TestApi.Response missing = api().get("/api/v1/workspaces/" + randomId, b.token());
        assertThat(foreign.status()).isEqualTo(404);
        assertThat(foreign.json().get("detail")).isEqualTo(missing.json().get("detail"));   // indistinguishable

        assertThat(api().patch("/api/v1/workspaces/" + ws, Map.of("name", "pwned"), b.token()).status()).isEqualTo(404);
        assertThat(api().delete("/api/v1/workspaces/" + ws, b.token()).status()).isEqualTo(404);
        assertThat(api().get("/api/v1/workspaces/" + ws, a.token()).json().get("name").asString()).isEqualTo("Private");
    }

    @Test
    void projectCrudWithDuplicateNameDetection() {
        Session a = api().newUser();
        String ws = createWorkspace(a, "W");
        String p1 = createProject(a, ws, "Thesis");

        assertThat(api().post("/api/v1/workspaces/" + ws + "/projects", Map.of("name", "thesis"), a.token()).status())
                .isEqualTo(409);
        String p2 = createProject(a, ws, "Interview prep");
        assertThat(api().patch("/api/v1/projects/" + p2, Map.of("name", "THESIS"), a.token()).status()).isEqualTo(409);

        TestApi.Response list = api().get("/api/v1/workspaces/" + ws + "/projects", a.token());
        assertThat(list.json().get("totalElements").asInt()).isEqualTo(2);

        assertThat(api().patch("/api/v1/projects/" + p1, Map.of("name", "Thesis v2", "description", "d"), a.token())
                .json().get("name").asString()).isEqualTo("Thesis v2");
        assertThat(api().delete("/api/v1/projects/" + p1, a.token()).status()).isEqualTo(204);
        assertThat(api().get("/api/v1/projects/" + p1, a.token()).status()).isEqualTo(404);
    }

    @Test
    void otherUsersCannotListCreateReadUpdateOrDeleteProjects() {
        Session a = api().newUser();
        Session b = api().newUser();
        String ws = createWorkspace(a, "A's");
        String p = createProject(a, ws, "Secret project");

        assertThat(api().get("/api/v1/workspaces/" + ws + "/projects", b.token()).status()).isEqualTo(404);
        assertThat(api().post("/api/v1/workspaces/" + ws + "/projects", Map.of("name", "intruder"), b.token()).status()).isEqualTo(404);
        assertThat(api().get("/api/v1/projects/" + p, b.token()).status()).isEqualTo(404);
        assertThat(api().patch("/api/v1/projects/" + p, Map.of("name", "x"), b.token()).status()).isEqualTo(404);
        assertThat(api().delete("/api/v1/projects/" + p, b.token()).status()).isEqualTo(404);
        assertThat(api().get("/api/v1/projects/" + p, a.token()).status()).isEqualTo(200);
    }

    @Test
    void deletingAWorkspaceDeletesItsProjects() {
        Session a = api().newUser();
        String ws = createWorkspace(a, "Temp");
        String p = createProject(a, ws, "Inner");

        api().delete("/api/v1/workspaces/" + ws, a.token());
        assertThat(api().get("/api/v1/projects/" + p, a.token()).status()).isEqualTo(404);
    }

    @Test
    void validationErrorsAreReported() {
        Session a = api().newUser();
        TestApi.Response res = api().post("/api/v1/workspaces", Map.of("name", ""), a.token());
        assertThat(res.status()).isEqualTo(400);
        assertThat(res.raw()).contains("\"field\":\"name\"");
        assertThat(api().get("/api/v1/workspaces/not-a-uuid", a.token()).status()).isEqualTo(400);
    }
}
