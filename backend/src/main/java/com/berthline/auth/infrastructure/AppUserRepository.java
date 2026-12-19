package com.berthline.auth.infrastructure;

import com.berthline.auth.domain.AppUser;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface AppUserRepository extends JpaRepository<AppUser, Long> {

    /** Callers pass a lower-cased email; stored emails are always lower case. */
    Optional<AppUser> findByEmail(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from AppUser u where u.id = :id")
    Optional<AppUser> findByIdForUpdate(Long id);

    /** Locks the account that owns a refresh token, serialising that user's session changes. */
    @Query(value = """
            SELECT u.id FROM app_user u
            WHERE u.id = (SELECT t.user_id FROM refresh_token t WHERE t.token_hash = :tokenHash)
            FOR UPDATE
            """, nativeQuery = true)
    Optional<Long> lockOwnerOfToken(String tokenHash);
}
