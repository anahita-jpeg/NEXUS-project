/*
 * Phase 2 gate for the backend: the full Spring context starts, the system endpoint answers,
 * Actuator reports UP, and the OpenAPI document is generated and contains our API.
 *
 * It starts the real application on a random port and makes real HTTP calls. That is slower than
 * a mocked unit test, but it is the only way to prove the wiring works (properties binding,
 * springdoc and Actuator configuration) rather than assuming it does.
 */
package dev.nexus.platform.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class FoundationSmokeTest {

    @Value("${local.server.port}")
    int port;

    private RestClient client() {
        return RestClient.create("http://127.0.0.1:" + port);
    }

    @Test
    void systemInfoReturnsNameAndVersion() {
        ResponseEntity<String> response = client().get().uri("/api/v1/system/info").retrieve().toEntity(String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"name\":\"Nexus\"").contains("\"version\"").contains("\"serverTime\"");
    }

    @Test
    void actuatorHealthIsUp() {
        String body = client().get().uri("/actuator/health").retrieve().body(String.class);

        assertThat(body).contains("\"status\":\"UP\"");
    }

    @Test
    void openApiDocumentDescribesTheVersionedApi() {
        String body = client().get().uri("/v3/api-docs").retrieve().body(String.class);

        assertThat(body).contains("\"openapi\"").contains("/api/v1/system/info");
        // Actuator endpoints must not be published as part of the public API contract.
        assertThat(body).doesNotContain("/actuator");
    }
}
