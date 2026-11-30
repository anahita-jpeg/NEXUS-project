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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
public abstract class IntegrationTest {

    @org.springframework.beans.factory.annotation.Value("${local.server.port}")
    protected int port;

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
        registry.add("nexus.ai.url", () -> "http://127.0.0.1:1");   // nothing listens: any unmocked call fails fast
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
