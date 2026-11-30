/*
 * Reads the authenticated user's id from the validated access token.
 *
 * Controllers take `@AuthenticationPrincipal Jwt jwt` and call CurrentUser.id(jwt). The `sub` claim holds the
 * user's UUID; it was set by TokenService when the token was signed, so it can be trusted once the signature
 * has been verified. User ids are NEVER taken from request bodies or query parameters.
 */
package dev.nexus.platform.security;

import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;

public final class CurrentUser {

    private CurrentUser() {
    }

    public static UUID id(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
