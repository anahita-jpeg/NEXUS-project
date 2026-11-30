/*
 * Data access for refresh tokens.
 *
 * findByTokenHashForUpdate takes a row lock (SELECT ... FOR UPDATE). If two requests try to rotate the same refresh
 * token at the same moment, the second waits for the first to commit and then sees the token as revoked. Without
 * the lock, both could pass the "is it active?" check and both get new tokens.
 */
package dev.nexus.identity.persistence;

import dev.nexus.identity.domain.RefreshToken;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from RefreshToken t where t.tokenHash = :tokenHash")
    Optional<RefreshToken> findByTokenHashForUpdate(String tokenHash);

    @Modifying
    @Query("update RefreshToken t set t.revokedAt = :now, t.revokedReason = 'REVOKED_ALL' where t.userId = :userId and t.revokedAt is null")
    int revokeAllForUser(UUID userId, Instant now);
}
