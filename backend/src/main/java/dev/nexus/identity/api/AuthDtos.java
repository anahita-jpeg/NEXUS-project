/*
 * Request/response DTOs for the auth API. Bean Validation annotations are checked by @Valid in the controller
 * before any business code runs. Violations become a 400 problem+json listing each invalid field.
 *
 * Password rules: at least 10 characters (length beats complexity rules), and at most 72, because BCrypt silently
 * ignores bytes beyond 72, and accepting longer passwords would give users a false sense of security.
 */
package dev.nexus.identity.api;

import dev.nexus.identity.domain.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(min = 10, max = 72) String password,
            @NotBlank @Size(max = 100) String displayName) {
    }

    public record LoginRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(max = 72) String password) {
    }

    public record UserResponse(UUID id, String email, String displayName, Instant createdAt) {
        public static UserResponse from(User user) {
            return new UserResponse(user.getId(), user.getEmail(), user.getDisplayName(), user.getCreatedAt());
        }
    }

    /** The refresh token is NOT in the body; it travels only in the HttpOnly cookie. */
    public record TokenResponse(String accessToken, String tokenType, Instant expiresAt, UserResponse user) {
    }
}
