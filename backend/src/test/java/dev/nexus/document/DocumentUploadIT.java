/*
 * Phase 6 gate: valid files are accepted and stored; empty, oversized, disguised, corrupt, path-traversal and
 * duplicate uploads are rejected or neutralized; other users cannot reach documents; deletion removes the file.
 */
package dev.nexus.document;

import static org.assertj.core.api.Assertions.assertThat;

import dev.nexus.support.IntegrationTest;
import dev.nexus.support.TestApi;
import dev.nexus.support.TestApi.Session;
import dev.nexus.support.TestFiles;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;

class DocumentUploadIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    private String project(Session s) {
        String ws = api().post("/api/v1/workspaces", Map.of("name", "Docs"), s.token()).json().get("id").asString();
        return api().post("/api/v1/workspaces/" + ws + "/projects", Map.of("name", "P"), s.token()).json().get("id").asString();
    }

    private TestApi.Response upload(Session s, String project, String name, byte[] bytes, String browserType) {
        return api().upload("/api/v1/projects/" + project + "/documents", name, bytes, browserType, s.token());
    }

    private Path storedFile(String documentId) {
        String key = jdbc.queryForObject("select storage_key from documents where id = ?", String.class, UUID.fromString(documentId));
        return STORAGE_ROOT.resolve(key);
    }

    @Test
    void acceptsEverySupportedTypeAndDetectsTheTypeFromContent() {
        Session a = api().newUser();
        String p = project(a);

        TestApi.Response pdf = upload(a, p, "report.pdf", TestFiles.pdf("Hello Nexus"), "application/pdf");
        TestApi.Response docx = upload(a, p, "notes.docx", TestFiles.docx("# Title", "Body"), "application/octet-stream");
        TestApi.Response txt = upload(a, p, "plain.txt", "Just text, ünïcødé ok".getBytes(StandardCharsets.UTF_8), "text/plain");
        TestApi.Response md = upload(a, p, "readme.md", "# Heading\n\nParagraph".getBytes(StandardCharsets.UTF_8), "text/markdown");

        assertThat(pdf.status()).isEqualTo(201);
        assertThat(pdf.json().get("fileType").asString()).isEqualTo("PDF");
        assertThat(docx.json().get("fileType").asString()).isEqualTo("DOCX");
        assertThat(txt.json().get("fileType").asString()).isEqualTo("TXT");
        assertThat(md.json().get("fileType").asString()).isEqualTo("MD");
        assertThat(pdf.headers().getLocation().toString()).endsWith("/api/v1/documents/" + pdf.json().get("id").asString());
        assertThat(Files.exists(storedFile(pdf.json().get("id").asString()))).isTrue();
        assertThat(api().get("/api/v1/projects/" + p + "/documents", a.token()).json().get("totalElements").asInt()).isEqualTo(4);
    }

    @Test
    void rejectsEmptyFiles() {
        Session a = api().newUser();
        assertThat(upload(a, project(a), "empty.txt", new byte[0], "text/plain").status()).isEqualTo(400);
    }

    @Test
    void rejectsUnsupportedExtensionsEvenWithAPlausibleMimeHeader() {
        Session a = api().newUser();
        assertThat(upload(a, project(a), "malware.exe", "MZ...".getBytes(), "application/pdf").status()).isEqualTo(415);
        assertThat(upload(a, project(a), "noextension", "text".getBytes(), "text/plain").status()).isEqualTo(415);
    }

    @Test
    void rejectsContentThatDoesNotMatchTheExtension() {
        Session a = api().newUser();
        String p = project(a);
        // A text file renamed to .pdf, a zip that is not a Word document, binary data renamed to .txt.
        assertThat(upload(a, p, "fake.pdf", "not a pdf".getBytes(), "application/pdf").status()).isEqualTo(415);
        assertThat(upload(a, p, "fake.docx", TestFiles.zip(new String[][] {{"a.txt", "x"}}), "application/zip").status()).isEqualTo(415);
        assertThat(upload(a, p, "binary.txt", new byte[] {1, 2, 0, 4}, "text/plain").status()).isEqualTo(415);
        assertThat(upload(a, p, "latin1.md", new byte[] {'c', 'a', 'f', (byte) 0xE9}, "text/markdown").status()).isEqualTo(415);
    }

    @Test
    void rejectsFilesOverTheSizeLimit() {
        Session a = api().newUser();
        byte[] big = new byte[20 * 1024 * 1024 + 10];
        java.util.Arrays.fill(big, (byte) 'a');
        TestApi.Response res = upload(a, project(a), "big.txt", big, "text/plain");
        assertThat(res.status()).isEqualTo(413);
        assertThat(res.headers().getContentType().toString()).contains("problem+json");
    }

    @Test
    void pathTraversalInFilenameIsNeutralized() {
        Session a = api().newUser();
        TestApi.Response res = upload(a, project(a), "..\\..\\..\\evil.txt", "content".getBytes(), "text/plain");

        assertThat(res.status()).isEqualTo(201);
        assertThat(res.json().get("filename").asString()).isEqualTo("evil.txt");
        Path stored = storedFile(res.json().get("id").asString()).toAbsolutePath().normalize();
        assertThat(stored).startsWith(STORAGE_ROOT.toAbsolutePath().normalize());
        assertThat(stored.getFileName().toString()).doesNotContain("evil");
    }

    @Test
    void duplicatesAreDetectedPerProject() {
        Session a = api().newUser();
        String p1 = project(a);
        String p2 = project(a);
        byte[] content = "same bytes".getBytes();

        String first = upload(a, p1, "a.txt", content, "text/plain").json().get("id").asString();
        TestApi.Response dup = upload(a, p1, "renamed.txt", content, "text/plain");
        assertThat(dup.status()).isEqualTo(409);
        assertThat(dup.json().get("existingDocumentId").asString()).isEqualTo(first);
        assertThat(upload(a, p2, "a.txt", content, "text/plain").status()).isEqualTo(201);
    }

    @Test
    void downloadReturnsTheOriginalBytesAsAnAttachment() {
        Session a = api().newUser();
        byte[] content = "<script>alert(1)</script>".getBytes();
        String id = upload(a, project(a), "page.md", content, "text/html").json().get("id").asString();

        var res = RestClient.create("http://127.0.0.1:" + port).get().uri("/api/v1/documents/" + id + "/content")
                .header("Authorization", "Bearer " + a.token())
                .exchange((req, r) -> new Object[] {r.getHeaders(), r.getBody().readAllBytes()});
        var headers = (org.springframework.http.HttpHeaders) res[0];
        assertThat((byte[]) res[1]).isEqualTo(content);
        assertThat(headers.getFirst("Content-Disposition")).startsWith("attachment");
        assertThat(headers.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(headers.getContentType().toString()).startsWith("text/markdown");   // never text/html
    }

    @Test
    void otherUsersCannotUploadListReadDownloadOrDelete() {
        Session a = api().newUser();
        Session b = api().newUser();
        String p = project(a);
        String id = upload(a, p, "secret.txt", "top secret".getBytes(), "text/plain").json().get("id").asString();

        assertThat(upload(b, p, "intrude.txt", "x".getBytes(), "text/plain").status()).isEqualTo(404);
        assertThat(api().get("/api/v1/projects/" + p + "/documents", b.token()).status()).isEqualTo(404);
        assertThat(api().get("/api/v1/documents/" + id, b.token()).status()).isEqualTo(404);
        assertThat(api().get("/api/v1/documents/" + id + "/content", b.token()).status()).isEqualTo(404);
        assertThat(api().delete("/api/v1/documents/" + id, b.token()).status()).isEqualTo(404);
        assertThat(api().get("/api/v1/documents/" + id, a.token()).status()).isEqualTo(200);
    }

    @Test
    void deletingADocumentRemovesTheStoredFile() {
        Session a = api().newUser();
        String id = upload(a, project(a), "gone.txt", "bye".getBytes(), "text/plain").json().get("id").asString();
        Path file = storedFile(id);

        assertThat(api().delete("/api/v1/documents/" + id, a.token()).status()).isEqualTo(204);
        assertThat(Files.exists(file)).isFalse();
        assertThat(api().get("/api/v1/documents/" + id, a.token()).status()).isEqualTo(404);
    }

    @Test
    void deletingAWorkspaceRemovesItsFiles() {
        Session a = api().newUser();
        String ws = api().post("/api/v1/workspaces", Map.of("name", "W"), a.token()).json().get("id").asString();
        String p = api().post("/api/v1/workspaces/" + ws + "/projects", Map.of("name", "P"), a.token()).json().get("id").asString();
        Path file = storedFile(upload(a, p, "x.txt", "x".getBytes(), "text/plain").json().get("id").asString());

        api().delete("/api/v1/workspaces/" + ws, a.token());
        assertThat(Files.exists(file)).isFalse();
    }
}
