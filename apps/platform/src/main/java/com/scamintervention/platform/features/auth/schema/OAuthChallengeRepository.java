package com.scamintervention.platform.features.auth.schema;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OAuthChallengeRepository extends JpaRepository<OAuthChallengeEntity, UUID> {

    /**
     * Uses a challenge once, only if its nonce matches and it has not expired. Returns 0 for an
     * unknown, mismatched, expired or already used challenge, so concurrent requests cannot both win.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update OAuthChallengeEntity c set c.consumedAt = :now
            where c.id = :id and c.nonceHash = :nonceHash and c.consumedAt is null and c.expiresAt > :now
            """)
    int consume(@Param("id") UUID id, @Param("nonceHash") String nonceHash, @Param("now") Instant now);
}
