/*
 * Phase 4 gate: registration, login, token validation, refresh rotation, reuse detection, logout and brute-force
 * throttling, all tested over real HTTP against real PostgreSQL. It covers the failure paths, not just the happy path.
 */
package dev.nexus.identity;

import static org.assertj.core.api.Assertions.assertThat;

import dev.nexus.support.IntegrationTest;
import dev.nexus.support.TestApi;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

class AuthIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtEncoder realEncoder;

    private static Map<String, String> creds(String email, String password) {
        return Map.of("email", email, "password", password);
    }

    @Test
    void registerStoresOnlyABcryptHashAndNeverReturnsThePassword() {
        String email = "Reg-" + UUID.randomUUID() + "@Example.com";
        TestApi.Response res = api().post("/api/v1/auth/register",
                Map.of("email", email, "password", "a-very-long-password", "displayName", "Ana"), null);

        assertThat(res.status()).isEqualTo(201);
        assertThat(res.raw()).doesNotContain("a-very-long-password").doesNotContainIgnoringCase("hash");
        assertThat(res.json().get("email").asString()).isEqualTo(email.toLowerCase());
        String hash = jdbc.queryForObject("select password_hash from users where lower(email) = lower(?)", String.class, email);
        assertThat(hash).startsWith("$2a$10$");
    }

    @Test
    void duplicateEmailInDifferentCaseIsConflict() {
        String email = "dup-" + UUID.randomUUID() + "@example.com";
        var body = Map.of("email", email, "password", "a-very-long-password", "displayName", "A");
        assertThat(api().post("/api/v1/auth/register", body, null).status()).isEqualTo(201);

        var again = Map.of("email", email.toUpperCase(), "password", "a-very-long-password", "displayName", "A");
        assertThat(api().post("/api/v1/auth/register", again, null).status()).isEqualTo(409);
    }

    @Test
    void invalidRegistrationListsFieldErrors() {
        TestApi.Response res = api().post("/api/v1/auth/register",
                Map.of("email", "not-an-email", "password", "short", "displayName", ""), null);

        assertThat(res.status()).isEqualTo(400);
        assertThat(res.raw()).contains("\"field\":\"email\"").contains("\"field\":\"password\"").contains("\"field\":\"displayName\"");
    }

    @Test
    void wrongPasswordAndUnknownEmailGiveTheSameAnswer() {
        TestApi.Session s = api().newUser();
        TestApi.Response wrongPw = api().post("/api/v1/auth/login", creds(s.email(), "wrong-password-123"), null);
        TestApi.Response unknown = api().post("/api/v1/auth/login", creds("nobody-" + UUID.randomUUID() + "@example.com", "whatever-123"), null);

        assertThat(wrongPw.status()).isEqualTo(401);
        assertThat(unknown.status()).isEqualTo(401);
        assertThat(wrongPw.json().get("detail")).isEqualTo(unknown.json().get("detail"));
    }

    @Test
    void protectedEndpointRequiresAValidToken() {
        TestApi.Session s = api().newUser();

        assertThat(api().get("/api/v1/auth/me", s.token()).json().get("email").asString()).isEqualTo(s.email());
        TestApi.Response noToken = api().get("/api/v1/auth/me", null);
        assertThat(noToken.status()).isEqualTo(401);
        assertThat(noToken.headers().getContentType().toString()).contains("problem+json");
        assertThat(api().get("/api/v1/auth/me", "garbage.token.value").status()).isEqualTo(401);
    }

    @Test
    void expiredTokenIsRejected() {
        TestApi.Session s = api().newUser();
        Instant past = Instant.now().minusSeconds(3600);
        String expired = sign(realEncoder, s.userId(), past.minusSeconds(900), past);

        assertThat(api().get("/api/v1/auth/me", expired).status()).isEqualTo(401);
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() {
        TestApi.Session s = api().newUser();
        byte[] otherKey = "a-completely-different-signing-key-0123456789".getBytes();
        JwtEncoder forger = new NimbusJwtEncoder(new ImmutableSecret<>(new SecretKeySpec(otherKey, "HmacSHA256")));
        String forged = sign(forger, s.userId(), Instant.now(), Instant.now().plusSeconds(600));

        assertThat(api().get("/api/v1/auth/me", forged).status()).isEqualTo(401);
    }

    @Test
    void refreshRotatesTheTokenAndReuseRevokesTheWholeFamily() {
        TestApi.Session s = api().newUser();
        Map<String, String> cookie1 = Map.of("Cookie", "nexus_refresh=" + s.refreshCookie());

        TestApi.Response first = api().call(HttpMethod.POST, "/api/v1/auth/refresh", null, null, cookie1);
        assertThat(first.status()).isEqualTo(200);
        String rotated = first.cookie("nexus_refresh");
        assertThat(rotated).isNotBlank().isNotEqualTo(s.refreshCookie());
        assertThat(first.headers().getFirst("Set-Cookie")).contains("HttpOnly").contains("SameSite=Strict").contains("Path=/api/v1/auth");

        // Replaying the OLD token after the grace period = suspected theft: rejected, and the rotated token is revoked too.
        jdbc.update("update refresh_tokens set revoked_at = now() - interval '2 minutes' where token_hash = ?",
                dev.nexus.identity.application.TokenService.hash(s.refreshCookie()));
        assertThat(api().call(HttpMethod.POST, "/api/v1/auth/refresh", null, null, cookie1).status()).isEqualTo(401);
        assertThat(api().call(HttpMethod.POST, "/api/v1/auth/refresh", null, null,
                Map.of("Cookie", "nexus_refresh=" + rotated)).status()).isEqualTo(401);
    }

    @Test
    void justRotatedTokenPresentedAgainIsABenignRaceNotTheft() {
        // A page reload aborted the response that carried the rotated cookie, so the browser sends the old one again.
        TestApi.Session s = api().newUser();
        Map<String, String> oldCookie = Map.of("Cookie", "nexus_refresh=" + s.refreshCookie());
        TestApi.Response first = api().call(HttpMethod.POST, "/api/v1/auth/refresh", null, null, oldCookie);
        assertThat(first.status()).isEqualTo(200);

        TestApi.Response again = api().call(HttpMethod.POST, "/api/v1/auth/refresh", null, null, oldCookie);
        assertThat(again.status()).isEqualTo(200);
        // Nothing was revoked: the token from the first refresh still works.
        assertThat(api().call(HttpMethod.POST, "/api/v1/auth/refresh", null, null,
                Map.of("Cookie", "nexus_refresh=" + first.cookie("nexus_refresh"))).status()).isEqualTo(200);
    }

    @Test
    void aTokenRevokedByLogoutIsNeverGivenGrace() {
        TestApi.Session s = api().newUser();
        Map<String, String> cookie = Map.of("Cookie", "nexus_refresh=" + s.refreshCookie());
        api().call(HttpMethod.POST, "/api/v1/auth/logout", null, null, cookie);
        assertThat(api().call(HttpMethod.POST, "/api/v1/auth/refresh", null, null, cookie).status()).isEqualTo(401);
    }

    @Test
    void logoutRevokesTheRefreshToken() {
        TestApi.Session s = api().newUser();
        Map<String, String> cookie = Map.of("Cookie", "nexus_refresh=" + s.refreshCookie());

        TestApi.Response logout = api().call(HttpMethod.POST, "/api/v1/auth/logout", null, null, cookie);
        assertThat(logout.status()).isEqualTo(204);
        assertThat(logout.headers().getFirst("Set-Cookie")).contains("Max-Age=0");
        assertThat(api().call(HttpMethod.POST, "/api/v1/auth/refresh", null, null, cookie).status()).isEqualTo(401);
    }

    @Test
    void repeatedFailuresLockTheAccountTemporarily() {
        TestApi.Session s = api().newUser();
        for (int i = 0; i < 5; i++) {
            assertThat(api().post("/api/v1/auth/login", creds(s.email(), "wrong-password-" + i), null).status()).isEqualTo(401);
        }
        // Even the correct password is refused while locked.
        assertThat(api().post("/api/v1/auth/login", creds(s.email(), "correct-horse-battery"), null).status()).isEqualTo(429);
    }

    private static String sign(JwtEncoder encoder, UUID userId, Instant issuedAt, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer("nexus").subject(userId.toString())
                .issuedAt(issuedAt).expiresAt(expiresAt).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }
}
