/*
 * Data access for users. Spring Data JPA generates the implementation at start-up from the method names
 * (no SQL is written by hand). Lookups go through lower(email) to match the case-insensitive unique index.
 */
package dev.nexus.identity.persistence;

import dev.nexus.identity.domain.User;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface UserRepository extends JpaRepository<User, UUID> {

    @Query("select u from User u where lower(u.email) = lower(:email)")
    Optional<User> findByEmailIgnoreCase(String email);

    @Query("select count(u) > 0 from User u where lower(u.email) = lower(:email)")
    boolean existsByEmailIgnoreCase(String email);
}
