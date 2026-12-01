/*
 * Phase 3 gate: migrations run on real PostgreSQL, the database is reported healthy, errors are RFC 9457
 * problem+json with a request id, and the constraints we rely on are actually enforced by the database.
 */
package dev.nexus.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.nexus.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatusCode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;

class DatabaseFoundationIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Value("${local.server.port}")
    int port;

    @Test
    void flywayAppliedEveryMigrationSuccessfully() {
        Integer failed = jdbc.queryForObject("select count(*) from flyway_schema_history where not success", Integer.class);
        Integer applied = jdbc.queryForObject("select count(*) from flyway_schema_history where success", Integer.class);
        assertThat(failed).isZero();
        assertThat(applied).isGreaterThanOrEqualTo(1);
    }

    @Test
    void emailUniquenessIsCaseInsensitiveInTheDatabaseItself() {
        String email = "dup-" + UUID.randomUUID() + "@example.com";
        String insert = "insert into users (id, email, password_hash, display_name) values (?, ?, 'x', 'x')";
        jdbc.update(insert, UUID.randomUUID(), email);

        assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), email.toUpperCase()))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void healthIncludesDatabaseAndIsUp() {
        // Actuator is served on the management port (a random free port in tests), not the application port.
        String body = RestClient.create("http://127.0.0.1:" + managementPort).get().uri("/actuator/health/readiness")
                .retrieve().body(String.class);
        assertThat(body).contains("\"status\":\"UP\"");
    }

    @Test
    void unknownRouteIs401WhenAnonymousAnd404ProblemJsonWhenAuthenticated() {
        // Deny-by-default: anonymous callers cannot even discover which routes exist.
        var anonymous = RestClient.create("http://127.0.0.1:" + port).get().uri("/api/v1/does-not-exist")
                .header("X-Request-Id", "test-request-0001")
                .exchange((req, res) -> new Object[] {res.getStatusCode(), new String(res.getBody().readAllBytes())});
        assertThat((HttpStatusCode) anonymous[0]).isEqualTo(HttpStatusCode.valueOf(401));
        assertThat((String) anonymous[1]).contains("\"requestId\":\"test-request-0001\"");

        var token = api().newUser().token();
        var response = RestClient.create("http://127.0.0.1:" + port).get().uri("/api/v1/does-not-exist")
                .header("X-Request-Id", "test-request-0002").header("Authorization", "Bearer " + token)
                .exchange((req, res) -> new Object[] {res.getStatusCode(), res.getHeaders().getContentType(),
                        new String(res.getBody().readAllBytes())});

        assertThat((HttpStatusCode) response[0]).isEqualTo(HttpStatusCode.valueOf(404));
        assertThat(String.valueOf(response[1])).contains("application/problem+json");
        assertThat((String) response[2]).contains("\"requestId\":\"test-request-0002\"").contains("\"status\":404");
    }
}
