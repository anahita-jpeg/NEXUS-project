/*
 * Base class for backend integration tests: full Spring context + real HTTP + real PostgreSQL 18.
 *
 * PostgreSQL is an embedded instance (zonky embedded-postgres) started ONCE per test JVM and shared by every
 * test class. Spring caches application contexts between test classes, so start-up cost is paid once.
 * Flyway migrates the schema at context start, exactly as in production, so these tests also prove the
 * migrations work on a real PostgreSQL (not H2, which has a different SQL dialect).
 *
 * Isolation strategy: tests do not roll back (they go through real HTTP, i.e. separate transactions).
 * Instead every test creates its own users/data with unique emails, so tests never depend on each other.
 */
package dev.nexus.support;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        // RANDOM_PORT randomises only server.port. The management port is randomised separately, otherwise tests
        // would bind 8081 (the default) and fail, or collide, while a local Nexus backend is running.
        "management.server.port=0",
        "management.server.address=127.0.0.1",
        // Spans are never shipped from tests, whatever the developer's shell has set. Only the OTLP exporter is
        // switched off: the global management.tracing.export.enabled would also remove trace propagation.
        "management.tracing.export.otlp.enabled=false",
        // No JSON log file from tests even if NEXUS_LOG_FILE is set in the shell. Inline properties are applied
        // before logging initialises (a @DynamicPropertySource would be too late for logging.*).
        "logging.file.name="
})
// Spring Boot's test support disables every metrics exporter by default (MetricsContextCustomizerFactory), which
// would also remove /actuator/prometheus. Opt back in so the scrape endpoint is tested as it runs in production.
// OTLP metrics push stays off: application.yml disables it by name, which wins over this default.
@AutoConfigureMetrics
public abstract class IntegrationTest {

    @org.springframework.beans.factory.annotation.Value("${local.server.port}")
    protected int port;

    /**
     * Actuator runs on its own port (application.yml: management.server.port). Tests set it to 0 below, so every
     * test context gets a free ephemeral port and never collides with a running backend (8080/8081).
     */
    @org.springframework.boot.test.web.server.LocalManagementPort
    protected int managementPort;

    @org.springframework.beans.factory.annotation.Autowired
    protected tools.jackson.databind.json.JsonMapper jsonMapper;

    protected TestApi api() {
        return new TestApi(port, jsonMapper);
    }

    private static EmbeddedPostgres postgres;

    static synchronized EmbeddedPostgres postgres() {
        if (postgres == null) {
            try {
                postgres = EmbeddedPostgres.builder().start();
            } catch (IOException e) {
                throw new UncheckedIOException("Could not start embedded PostgreSQL", e);
            }
            // Stop the server when the test JVM exits.
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    postgres.close();
                } catch (IOException ignored) {
                    // best effort at JVM shutdown
                }
            }));
        }
        return postgres;
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> postgres().getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "postgres");
        // Test-only signing key (32+ bytes, base64). Never used outside tests.
        registry.add("nexus.security.jwt-secret", () -> TEST_JWT_SECRET);
        registry.add("nexus.documents.storage-root", () -> STORAGE_ROOT.toString());
        // Background loops are off in tests; tests drive the worker/janitor explicitly for determinism.
        registry.add("nexus.processing.enabled", () -> "false");
        registry.add("nexus.ai.vector-cleanup-enabled", () -> "false");
        registry.add("nexus.ai.service-token", () -> "test-service-token-0123456789abcdef");
        // Nothing listens on port 1: any unmocked call fails fast. A test class that runs a stub AI service registers
        // nexus.test.ai-url in its own @DynamicPropertySource (the base class's registration would otherwise win).
        registry.add("nexus.ai.url", () -> "${nexus.test.ai-url:http://127.0.0.1:1}");
    }

    /** Uploaded files go to a throwaway directory, never into the real <repo>/storage. */
    public static final java.nio.file.Path STORAGE_ROOT = createStorageRoot();

    private static java.nio.file.Path createStorageRoot() {
        try {
            return java.nio.file.Files.createTempDirectory("nexus-test-storage");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static final String TEST_JWT_SECRET = "dGVzdC1vbmx5LWp3dC1zZWNyZXQtZm9yLW5leHVzLWludGVncmF0aW9uLXRlc3Rz";
}
