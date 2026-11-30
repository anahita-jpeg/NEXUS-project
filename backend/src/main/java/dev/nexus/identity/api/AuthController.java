/*
 * REST endpoints for authentication (/api/v1/auth). HTTP concerns only: validation, status codes and the refresh
 * cookie. All decisions are made in AuthService.
 *
 * Refresh cookie attributes, and why:
 *   HttpOnly           : JavaScript cannot read it, so an XSS bug cannot steal the long-lived credential.
 *   Secure             : only sent over HTTPS (browsers also allow it on http://localhost for development).
 *   SameSite=Strict    : never sent on requests initiated by other sites (CSRF protection).
 *   Path=/api/v1/auth  : sent only to refresh/logout, not with every API call.
 */
package dev.nexus.identity.api;

import dev.nexus.identity.api.AuthDtos.LoginRequest;
import dev.nexus.identity.api.AuthDtos.RegisterRequest;
import dev.nexus.identity.api.AuthDtos.TokenResponse;
import dev.nexus.identity.api.AuthDtos.UserResponse;
import dev.nexus.identity.application.AuthService;
import dev.nexus.identity.application.AuthService.AuthResult;
import dev.nexus.platform.security.CurrentUser;
import dev.nexus.platform.security.SecurityProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth", description = "Registration, login, token refresh and logout")
public class AuthController {

    static final String REFRESH_COOKIE = "nexus_refresh";
    private static final String COOKIE_PATH = "/api/v1/auth";

    private final AuthService auth;
    private final SecurityProperties props;

    public AuthController(AuthService auth, SecurityProperties props) {
        this.auth = auth;
        this.props = props;
    }

    @PostMapping("/register")
    @Operation(summary = "Create an account (does not log in)")
    public ResponseEntity<UserResponse> register(@Valid @RequestBody RegisterRequest request) {
        var user = auth.register(request.email(), request.password(), request.displayName());
        return ResponseEntity.status(HttpStatus.CREATED).body(UserResponse.from(user));
    }

    @PostMapping("/login")
    @Operation(summary = "Log in; returns an access token and sets the refresh-token cookie")
    public ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest request) {
        return withTokens(auth.login(request.email(), request.password()));
    }

    @PostMapping("/refresh")
    @Operation(summary = "Rotate the refresh-token cookie and return a new access token")
    public ResponseEntity<TokenResponse> refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken) {
        return withTokens(auth.refresh(refreshToken));
    }

    @PostMapping("/logout")
    @Operation(summary = "Revoke the refresh token and clear the cookie")
    public ResponseEntity<Void> logout(@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken) {
        auth.logout(refreshToken);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString()).build();
    }

    @GetMapping("/me")
    @Operation(summary = "The authenticated user's profile")
    public UserResponse me(@AuthenticationPrincipal Jwt jwt) {
        return UserResponse.from(auth.currentUser(CurrentUser.id(jwt)));
    }

    private ResponseEntity<TokenResponse> withTokens(AuthResult result) {
        TokenResponse body = new TokenResponse(result.accessToken(), "Bearer", result.accessTokenExpiresAt(),
                UserResponse.from(result.user()));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(result.refreshToken(), props.refreshTokenTtl()).toString())
                .body(body);
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true)
                .secure(props.refreshCookieSecure())
                .sameSite("Strict")
                .path(COOKIE_PATH)
                .maxAge(maxAge)
                .build();
    }
}
