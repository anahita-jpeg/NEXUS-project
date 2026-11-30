/*
 * A refresh token record (identity module). Only the SHA-256 hash of the token is stored. The raw value exists
 * only in the user's HttpOnly cookie, so someone who reads the database cannot use the stored values to log in.
 *
 * Lifecycle: created at login, then "rotated" on every refresh (old one revoked, new one issued). If an already
 * revoked token is presented again, it was probably stolen and replayed, so AuthService revokes every token of that user.
 */
package dev.nexus.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;

@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    /** ROTATED (replaced by refresh), LOGOUT, or REVOKED_ALL (reuse detected / all sessions ended). */
    @Column(name = "revoked_reason", length = 16)
    private String revokedReason;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected RefreshToken() {
    }

    public RefreshToken(UUID userId, String tokenHash, Instant expiresAt) {
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }

    public boolean isActive(Instant now) {
        return revokedAt == null && expiresAt.isAfter(now);
    }

    public boolean isRevoked() {
        return revokedAt != null;
    }

    public void revoke(Instant now, String reason) {
        if (revokedAt == null) {
            revokedAt = now;
            revokedReason = reason;
        }
    }

    /**
     * True if this token was replaced by a normal rotation less than `grace` ago. Presenting it again is then almost
     * certainly a benign race (a reload aborted the response that carried the new cookie, or two tabs refreshed at
     * once), not theft.
     */
    public boolean rotatedWithin(Instant now, java.time.Duration grace) {
        return "ROTATED".equals(revokedReason) && revokedAt != null && revokedAt.isAfter(now.minus(grace));
    }

    public UUID getUserId() {
        return userId;
    }
}
