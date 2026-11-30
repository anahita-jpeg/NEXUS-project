/*
 * Business logic of authentication: register, login, refresh (with rotation) and logout.
 *
 * Request flow for login:
 *   AuthController.login → AuthService.login → check throttle → load user → BCrypt compare →
 *   issue access JWT + new refresh token (hash stored) → controller sets the refresh cookie and returns the JWT.
 *
 * Every method is @Transactional, so its database changes commit or roll back together. For example, rotation
 * (revoke old + insert new refresh token) can never half-happen.
 */
package dev.nexus.identity.application;

import dev.nexus.identity.domain.RefreshToken;
import dev.nexus.identity.domain.User;
import dev.nexus.identity.persistence.RefreshTokenRepository;
import dev.nexus.identity.persistence.UserRepository;
import dev.nexus.platform.security.SecurityProperties;
import dev.nexus.platform.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final String INVALID_CREDENTIALS = "Invalid email or password";

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final LoginThrottle throttle;
    private final SecurityProperties props;
    private final Clock clock;
    /** Hash of a random string, compared against when the email is unknown (see login). */
    private final String dummyHash;

    public AuthService(UserRepository users, RefreshTokenRepository refreshTokens, PasswordEncoder passwordEncoder,
            TokenService tokenService, LoginThrottle throttle, SecurityProperties props, Clock clock) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.throttle = throttle;
        this.props = props;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public User register(String email, String password, String displayName) {
        String normalized = normalize(email);
        // A friendly 409 for the common case. The unique index still protects against two simultaneous
        // registrations; that DataIntegrityViolationException also becomes 409 in GlobalExceptionHandler.
        if (users.existsByEmailIgnoreCase(normalized)) {
            throw ApiException.conflict("An account with this email already exists");
        }
        User user = users.save(new User(normalized, passwordEncoder.encode(password), displayName.trim()));
        log.info("Registered user {}", user.getId());   // log the id, never the email or password
        return user;
    }

    @Transactional
    public AuthResult login(String email, String password) {
        String normalized = normalize(email);
        if (throttle.isLocked(normalized)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests",
                    "Too many failed login attempts. Try again later.");
        }
        User user = users.findByEmailIgnoreCase(normalized).orElse(null);
        // Always run one BCrypt comparison, even for unknown emails. Otherwise "unknown email" would answer
        // noticeably faster than "wrong password", and response times would reveal which emails are registered.
        boolean ok = passwordEncoder.matches(password, user != null ? user.getPasswordHash() : dummyHash) && user != null;
        if (!ok) {
            throttle.recordFailure(normalized);
            throw ApiException.unauthorized(INVALID_CREDENTIALS);
        }
        throttle.recordSuccess(normalized);
        return issueTokens(user);
    }

    /**
     * Exchanges a valid refresh token for a new access token AND a new refresh token (rotation).
     *
     * Presenting a token that was already revoked:
     *  - ROTATED less than `refreshReuseGrace` ago → a benign race (a reload aborted the response carrying the new
     *    cookie, or two tabs refreshed together). A fresh token pair is issued; the session continues.
     *  - anything else (older, or revoked by logout) → someone is replaying an old, possibly stolen token, so every
     *    session of that user is revoked. noRollbackFor keeps that revocation committed even though we then throw.
     * The grace period is the usual trade-off ("reuse interval"): a thief replaying a token within those seconds
     * would get a session, but rotation still detects any later replay.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public AuthResult refresh(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw ApiException.unauthorized("Missing refresh token");
        }
        Instant now = clock.instant();
        RefreshToken token = refreshTokens.findByTokenHashForUpdate(TokenService.hash(rawRefreshToken))
                .orElseThrow(() -> ApiException.unauthorized("Invalid refresh token"));
        if (token.rotatedWithin(now, props.refreshReuseGrace())) {
            log.debug("Recently rotated refresh token presented again for user {} (benign race)", token.getUserId());
            User user = users.findById(token.getUserId()).orElseThrow(() -> ApiException.unauthorized("Invalid refresh token"));
            return issueTokens(user);
        }
        if (token.isRevoked()) {
            int revoked = refreshTokens.revokeAllForUser(token.getUserId(), now);
            log.warn("Refresh token reuse detected for user {}; revoked {} active token(s)", token.getUserId(), revoked);
            throw ApiException.unauthorized("Invalid refresh token");
        }
        if (!token.isActive(now)) {
            throw ApiException.unauthorized("Refresh token expired");
        }
        token.revoke(now, "ROTATED");
        User user = users.findById(token.getUserId()).orElseThrow(() -> ApiException.unauthorized("Invalid refresh token"));
        return issueTokens(user);
    }

    /** Revokes the presented refresh token. Idempotent: logging out twice, or with no cookie, is not an error. */
    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        refreshTokens.findByTokenHashForUpdate(TokenService.hash(rawRefreshToken))
                .ifPresent(t -> t.revoke(clock.instant(), "LOGOUT"));
    }

    @Transactional(readOnly = true)
    public User currentUser(UUID userId) {
        return users.findById(userId).orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
    }

    private AuthResult issueTokens(User user) {
        TokenService.IssuedAccessToken access = tokenService.issueAccessToken(user);
        String refresh = tokenService.newRefreshTokenValue();
        refreshTokens.save(new RefreshToken(user.getId(), TokenService.hash(refresh),
                clock.instant().plus(props.refreshTokenTtl())));
        return new AuthResult(user, access.value(), access.expiresAt(), refresh);
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    public record AuthResult(User user, String accessToken, Instant accessTokenExpiresAt, String refreshToken) {
    }
}
