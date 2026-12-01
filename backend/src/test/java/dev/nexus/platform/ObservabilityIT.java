/*
 * End-to-end proof of the backend's telemetry wiring (docs/OBSERVABILITY.md):
 *
 *   - Trace context PROPAGATES: a request that arrives with a W3C `traceparent` header continues that trace, and the
 *     backend's call to the AI service carries the SAME trace id in its own `traceparent`. That is what lets Grafana
 *     Tempo show one trace across browser-proxy → backend → AI service.
 *   - Outgoing calls are measured with the URI TEMPLATE as the `uri` label, never a concrete document id.
 *   - The custom processing metrics are present in the Prometheus scrape from start-up.
 *
 * Unlike the other integration tests the AI service is not a Mockito mock here: nexus.ai.url points at a tiny JDK
 * HTTP server in this JVM, so the real AiServiceClient, RestClient and observation instrumentation run.
 * (This needs its own Spring context; it is started once for this class.)
 */
package dev.nexus.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import dev.nexus.knowledge.application.AiServiceClient;
import dev.nexus.support.IntegrationTest;
import dev.nexus.support.TestApi;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.client.RestClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class ObservabilityIT extends IntegrationTest {

    /** What the stub AI service saw of one request. */
    record Seen(String method, String path, String traceparent) {
    }

    private static final Queue<Seen> SEEN = new ConcurrentLinkedQueue<>();
    private static final HttpServer AI = startStubAi();

    private static HttpServer startStubAi() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                SEEN.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("traceparent")));
                exchange.getRequestBody().readAllBytes();
                // Good enough for every call this test makes: search reads model+hits, the others ignore the body.
                byte[] body = "{\"model\":\"stub\",\"hits\":[]}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void aiServiceUrl(DynamicPropertyRegistry registry) {
        registry.add("nexus.test.ai-url", () -> "http://127.0.0.1:" + AI.getAddress().getPort());
    }

    @AfterAll
    static void stopStubAi() {
        AI.stop(0);
    }

    @Autowired
    AiServiceClient aiClient;

    @Autowired
    org.springframework.context.ApplicationContext context;

    @BeforeEach
    void clear() {
        SEEN.clear();
    }

    private String scrape() {
        return RestClient.create("http://127.0.0.1:" + managementPort).get().uri("/actuator/prometheus")
                .retrieve().body(String.class);
    }

    @Test
    void anIncomingTraceIsContinuedIntoTheAiServiceCall() {
        TestApi.Session user = api().newUser();
        String workspace = api().post("/api/v1/workspaces", Map.of("name", "Obs"), user.token()).json().get("id").asString();
        String traceId = UUID.randomUUID().toString().replace("-", "");
        String parentSpan = "00f067aa0ba902b7";

        int status = RestClient.create("http://127.0.0.1:" + port).post()
                .uri("/api/v1/workspaces/" + workspace + "/search")
                .header("Authorization", "Bearer " + user.token())
                .header("traceparent", "00-" + traceId + "-" + parentSpan + "-01")
                .header("Content-Type", "application/json")
                .body("{\"query\":\"revenue\"}")
                .exchange((req, res) -> res.getStatusCode().value());

        assertThat(status).isEqualTo(200);
        Seen search = SEEN.stream().filter(s -> s.path().equals("/v1/search")).findFirst().orElseThrow();
        assertThat(search.traceparent()).as("traceparent sent to the AI service")
                .matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01")
                // Same trace...
                .startsWith("00-" + traceId + "-")
                // ...but a new span: the backend's own client span is the parent on the AI side.
                .doesNotContain(parentSpan);
    }

    @Test
    void spansAreNotShippedUnlessExportIsEnabled() {
        // Propagation is on (test above), but with NEXUS_TRACING_EXPORT_ENABLED unset there is no exporter, so a
        // stopped Tempo never produces connection warnings.
        assertThat(context.getBeanNamesForType(io.opentelemetry.sdk.trace.export.SpanExporter.class)).isEmpty();
    }

    @Test
    void outgoingCallsAreMeasuredByUriTemplateNotByDocumentId() {
        UUID documentId = UUID.randomUUID();

        aiClient.indexDocument(documentId, UUID.randomUUID(), UUID.randomUUID(), List.of());

        assertThat(SEEN).extracting(Seen::path).contains("/v1/vectors/documents/" + documentId);
        String metrics = scrape();
        assertThat(metrics).contains("uri=\"/v1/vectors/documents/{documentId}\"").doesNotContain(documentId.toString());
        assertThat(metrics).contains("http_client_requests_seconds_bucket");
    }

    @Test
    void processingMetricsArePublishedFromStartUp() {
        assertThat(scrape())
                .contains("nexus_processing_job_duration_seconds_bucket")
                .contains("outcome=\"succeeded\"").contains("outcome=\"retried\"")
                .contains("outcome=\"failed\"").contains("outcome=\"abandoned\"")
                .contains("nexus_processing_jobs_recovered_total")
                .contains("nexus_processing_queue_jobs{application=\"nexus-backend\",state=\"due\"}")
                .contains("nexus_processing_queue_oldest_due_age_seconds")
                .contains("nexus_processing_workers_busy")
                .contains("nexus_processing_workers_capacity");
    }
}
