/*
 * Small HTTP client for integration tests: sends real requests to the running test server and returns status,
 * headers and parsed JSON without throwing on 4xx/5xx, so tests can assert on error responses too.
 * Also provides helpers that register + log in a fresh user, since nearly every test needs one.
 */
package dev.nexus.support;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public class TestApi {

    public record Response(int status, HttpHeaders headers, JsonNode json, String raw) {
        public String cookie(String name) {
            List<String> setCookies = headers.getOrEmpty(HttpHeaders.SET_COOKIE);
            return setCookies.stream().filter(c -> c.startsWith(name + "="))
                    .map(c -> c.substring(name.length() + 1, c.indexOf(';') > 0 ? c.indexOf(';') : c.length()))
                    .findFirst().orElse(null);
        }
    }

    /** A logged-in test user: id, email and a valid access token. */
    public record Session(UUID userId, String email, String token, String refreshCookie) {
    }

    private final RestClient client;
    private final JsonMapper json;

    public TestApi(int port, JsonMapper json) {
        this.client = RestClient.builder().baseUrl("http://127.0.0.1:" + port).build();
        this.json = json;
    }

    public Response call(HttpMethod method, String path, Object body, String token, Map<String, String> extraHeaders) {
        RestClient.RequestBodySpec spec = client.method(method).uri(path);
        if (token != null) {
            spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        extraHeaders.forEach(spec::header);
        if (body != null) {
            spec.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        return spec.exchange((req, res) -> toResponse(res.getStatusCode().value(), res.getHeaders(), res.getBody().readAllBytes()));
    }

    public Response get(String path, String token) {
        return call(HttpMethod.GET, path, null, token, Map.of());
    }

    public Response post(String path, Object body, String token) {
        return call(HttpMethod.POST, path, body, token, Map.of());
    }

    public Response put(String path, Object body, String token) {
        return call(HttpMethod.PUT, path, body, token, Map.of());
    }

    public Response patch(String path, Object body, String token) {
        return call(HttpMethod.PATCH, path, body, token, Map.of());
    }

    public Response delete(String path, String token) {
        return call(HttpMethod.DELETE, path, null, token, Map.of());
    }

    /** Multipart upload of one file under the form field "file". */
    public Response upload(String path, String filename, byte[] content, String contentType, String token) {
        var parts = new LinkedMultiValueMap<String, Object>();
        HttpHeaders partHeaders = new HttpHeaders();
        partHeaders.setContentType(MediaType.parseMediaType(contentType));
        partHeaders.setContentDispositionFormData("file", filename);
        parts.add("file", new org.springframework.http.HttpEntity<>(new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return filename;
            }
        }, partHeaders));
        return client.post().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.MULTIPART_FORM_DATA).body(parts)
                .exchange((req, res) -> toResponse(res.getStatusCode().value(), res.getHeaders(), res.getBody().readAllBytes()));
    }

    public Session newUser() {
        String email = "user-" + UUID.randomUUID() + "@example.com";
        String password = "correct-horse-battery";
        Response reg = post("/api/v1/auth/register", Map.of("email", email, "password", password, "displayName", "Test User"), null);
        if (reg.status() != 201) {
            throw new IllegalStateException("register failed: " + reg.raw());
        }
        Response login = post("/api/v1/auth/login", Map.of("email", email, "password", password), null);
        if (login.status() != 200) {
            throw new IllegalStateException("login failed: " + login.raw());
        }
        return new Session(UUID.fromString(reg.json().get("id").asString()), email,
                login.json().get("accessToken").asString(), login.cookie("nexus_refresh"));
    }

    private Response toResponse(int status, HttpHeaders headers, byte[] bytes) throws IOException {
        String raw = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        JsonNode node = null;
        if (!raw.isBlank() && (raw.startsWith("{") || raw.startsWith("["))) {
            node = json.readTree(raw);
        }
        HttpHeaders copy = new HttpHeaders();
        copy.putAll(headers);
        return new Response(status, copy, node, raw);
    }
}
