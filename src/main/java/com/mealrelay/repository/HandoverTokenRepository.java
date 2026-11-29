package com.mealrelay.repository;

import com.mealrelay.entity.HandoverToken;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface HandoverTokenRepository extends JpaRepository<HandoverToken, Long> {

    Optional<HandoverToken> findByTokenHash(String tokenHash);

    /** The ids behind a token, read without loading the token row, so it can be locked and read fresh afterwards. */
    interface TokenRef {
        Long getId();

        Long getAssignmentId();
    }

    @Query("select t.id as id, t.assignment.id as assignmentId from HandoverToken t where t.tokenHash = :hash")
    Optional<TokenRef> findRefByHash(@Param("hash") String hash);

    /** Loads the token with a row lock, so a code can be used only once even if scanned twice at the same moment. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from HandoverToken t where t.id = :id")
    Optional<HandoverToken> lockById(@Param("id") Long id);

    /**
     * Revokes every unused, unrevoked token of an assignment, so a new code replaces the old one. The persistence
     * context is cleared so no stale copy of a revoked token can still be read as valid in the same transaction.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update HandoverToken t set t.revokedAt = :now, t.version = t.version + 1, t.updatedAt = :now
             where t.assignment.id = :assignmentId and t.usedAt is null and t.revokedAt is null""")
    int revokeLive(@Param("assignmentId") Long assignmentId, @Param("now") Instant now);
}
