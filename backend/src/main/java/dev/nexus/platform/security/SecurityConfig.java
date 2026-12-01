/*
 * Spring Security configuration: who may call what, and how a request proves who it is.
 *
 * Authentication model (see docs/SECURITY.md):
 *  - Access token: short-lived (15 min) JWT signed with HS256, sent as `Authorization: Bearer <jwt>`.
 *    The server keeps no session; each request is authenticated by verifying the signature, expiry and issuer.
 *  - Refresh token: long-lived random value in an HttpOnly, SameSite=Strict cookie scoped to /api/v1/auth.
 *    JavaScript cannot read it (blunting XSS token theft), and other sites cannot send it (blunting CSRF).
 *
 * CSRF protection is disabled because state-changing API calls authenticate with the Authorization header,
 * which a malicious site cannot make the browser attach. The only cookie-authenticated endpoints are
 * refresh/logout, and those are protected by SameSite=Strict.
 *
 * Authorization rules here are coarse (authenticated or not). Fine-grained rules (is this user a member of
 * this workspace?) live in the services, e.g. WorkspaceAccess, because they depend on data.
 */
package dev.nexus.platform.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, ProblemAuthenticationHandlers problems) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                                "/api/v1/auth/refresh", "/api/v1/auth/logout").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/system/info").permitAll()
                        // Probes on the application port (management.endpoint.health.probes.add-additional-paths).
                        // They return only {"status":"UP|DOWN"} (show-details: never).
                        .requestMatchers(HttpMethod.GET, "/livez", "/readyz").permitAll()
                        // Actuator is served ONLY on the loopback management port (application.yml), and only
                        // health, info and prometheus are exposed there at all. Prometheus scrapes anonymously, so the
                        // scrape endpoint is permitted by exact path. Every other actuator path (env, heapdump,
                        // configprops, beans, ...) is not exposed AND would still fall through to authenticated() below.
                        .requestMatchers(HttpMethod.GET, "/actuator/prometheus").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/error").permitAll()
                        // Deny by default: anything not listed above requires a valid access token.
                        .anyRequest().authenticated())
                .oauth2ResourceServer(rs -> rs
                        .jwt(jwt -> {})
                        .authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems))
                .exceptionHandling(e -> e.authenticationEntryPoint(problems).accessDeniedHandler(problems));
        return http.build();
    }

    /**
     * BCrypt with cost 10 (2^10 rounds, ~70 ms on this laptop): slow enough to make offline guessing expensive,
     * fast enough for login. Note that BCrypt ignores input beyond 72 bytes, hence the 72-character password limit.
     */
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }

    @Bean
    SecretKey jwtSigningKey(SecurityProperties props) {
        // Refuse the .env.example placeholder: a copied template would otherwise run with a publicly known key.
        if (props.jwtSecret().toLowerCase().contains("change-me")) {
            throw new IllegalStateException("nexus.security.jwt-secret is still the placeholder; generate a real secret");
        }
        byte[] key = decodeSecret(props.jwtSecret());
        if (key.length < 32) {
            throw new IllegalStateException("nexus.security.jwt-secret must be at least 32 bytes (256 bits)");
        }
        return new SecretKeySpec(key, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey jwtSigningKey) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(jwtSigningKey));
    }

    /** Verifies signature (HS256 only, so "alg: none" attacks fail), expiry/not-before (60 s skew) and issuer. */
    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtSigningKey, SecurityProperties props) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(jwtSigningKey).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(props.jwtIssuer()));
        return decoder;
    }

    /** Accepts base64 (recommended, what .env.example generates) or, failing that, raw UTF-8 text. */
    private static byte[] decodeSecret(String secret) {
        try {
            return Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException notBase64) {
            return secret.getBytes(StandardCharsets.UTF_8);
        }
    }
}
