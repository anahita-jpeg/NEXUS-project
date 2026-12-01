/*
 * Phase 2 gate for the backend: the full Spring context starts, the system endpoint answers,
 * Actuator reports UP, and the OpenAPI document is generated and contains our API.
 *
 * It starts the real application on a random port and makes real HTTP calls. That is slower than
 * a mocked unit test, but it is the only way to prove the wiring works (properties binding,
 * springdoc and Actuator configuration) rather than assuming it does.
 *
 * Actuator lives on a separate management port (IntegrationTest sets it to 0, i.e. a free ephemeral port), so the
 * Actuator tests below call `managementPort`, and the probe tests call the application `port`.
 */
package dev.nexus.platform.api;

import static org.assertj.core.api.Assertions.assertThat;

import dev.nexus.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;


class FoundationSmokeIT extends IntegrationTest {

    private RestClient app() {
        return RestClient.create("http://127.0.0.1:" + port);
    }

    private RestClient management() {
        return RestClient.create("http://127.0.0.1:" + managementPort);
    }

    /** Status code of a GET without throwing on 4xx/5xx; an optional bearer token. */
    private static int status(RestClient client, String path, String token) {
        var spec = client.get().uri(path);
        if (token != null) {
            spec = spec.header("Authorization", "Bearer " + token);
        }
        return spec.exchange((req, res) -> res.getStatusCode().value());
    }

    @Test
    void managementPortIsSeparateFromTheApplicationPort() {
        assertThat(managementPort).isPositive().isNotEqualTo(port).isNotEqualTo(8081);
    }

    @Test
    void systemInfoReturnsNameAndVersion() {
        ResponseEntity<String> response = app().get().uri("/api/v1/system/info").retrieve().toEntity(String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"name\":\"Nexus\"").contains("\"version\"").contains("\"serverTime\"");
    }

    @Test
    void actuatorHealthIsUpOnTheManagementPort() {
        String body = management().get().uri("/actuator/health").retrieve().body(String.class);

        assertThat(body).contains("\"status\":\"UP\"");
    }

    @Test
    void livenessAndReadinessProbesAreAnonymousOnTheApplicationPort() {
        for (String probe : new String[] {"/livez", "/readyz"}) {
            String body = app().get().uri(probe).retrieve().body(String.class);
            // Status only: show-details is never, so no component names, versions or hostnames leak.
            assertThat(body).as(probe).isEqualTo("{\"status\":\"UP\"}");
        }
    }

    @Test
    void prometheusScrapeIsAnonymousOnTheManagementPort() {
        // A request first, so that the HTTP server histogram has at least one series.
        app().get().uri("/api/v1/system/info").retrieve().toBodilessEntity();

        ResponseEntity<String> response = management().get().uri("/actuator/prometheus").retrieve().toEntity(String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody())
                .contains("http_server_requests_seconds_bucket")
                .contains("application=\"nexus-backend\"")
                .contains("jvm_memory_used_bytes");
    }

    @Test
    void actuatorIsNotServedOnTheApplicationPort() {
        // The security permits are path-based, so these reach routing on the app port too, and there is nothing
        // there: Actuator is mounted only on the management port.
        assertThat(status(app(), "/actuator/prometheus", null)).isEqualTo(404);
        assertThat(status(app(), "/actuator/health", null)).isEqualTo(404);
        // Any other actuator path is still refused to anonymous callers first (deny by default)...
        assertThat(status(app(), "/actuator/env", null)).isEqualTo(401);
        // ...and is not there for an authenticated user either.
        String token = api().newUser().token();
        assertThat(status(app(), "/actuator/env", token)).isEqualTo(404);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator", "/actuator/env", "/actuator/heapdump", "/actuator/configprops",
            "/actuator/beans", "/actuator/loggers", "/actuator/mappings", "/actuator/threaddump",
            "/actuator/metrics", "/actuator/shutdown"})
    void sensitiveActuatorEndpointsAreNeitherAnonymousNorExposed(String path) {
        // Layer 1: Spring Security refuses anonymous callers (only health, info and prometheus are permitted).
        assertThat(status(management(), path, null)).as("anonymous " + path).isEqualTo(401);
        // Layer 2: the endpoint is not exposed at all, so even an authenticated user gets 404, not data.
        String token = api().newUser().token();
        assertThat(status(management(), path, token)).as("authenticated " + path).isEqualTo(404);
    }

    @Test
    void openApiDocumentDescribesTheVersionedApi() {
        String body = app().get().uri("/v3/api-docs").retrieve().body(String.class);

        assertThat(body).contains("\"openapi\"").contains("/api/v1/system/info");
        // Actuator endpoints must not be published as part of the public API contract.
        assertThat(body).doesNotContain("/actuator");
    }
}
