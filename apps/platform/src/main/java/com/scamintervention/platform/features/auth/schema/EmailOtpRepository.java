package com.scamintervention.platform.features.auth.schema;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EmailOtpRepository extends JpaRepository<EmailOtpEntity, UUID> {

    /** The newest code for an address, whatever its state (for the resend cooldown). */
    Optional<EmailOtpEntity> findFirstByEmailAndPurposeOrderByCreatedAtDesc(String email, String purpose);

    long countByEmailAndPurposeAndCreatedAtAfter(String email, String purpose, Instant since);

    /** The newest code still usable: not consumed, not expired, attempts left. */
    @Query("""
            select o from EmailOtpEntity o
            where o.email = :email and o.purpose = :purpose and o.consumedAt is null
              and o.expiresAt > :now and o.attempts < :maxAttempts
            order by o.createdAt desc
            limit 1
            """)
    Optional<EmailOtpEntity> findActive(@Param("email") String email, @Param("purpose") String purpose,
            @Param("now") Instant now, @Param("maxAttempts") int maxAttempts);

    /** Retires every open code of an address (a newer one replaces them). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update EmailOtpEntity o set o.consumedAt = :now where o.email = :email and o.purpose = :purpose and o.consumedAt is null")
    int retireOpen(@Param("email") String email, @Param("purpose") String purpose, @Param("now") Instant now);

    /** Counts a wrong guess. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update EmailOtpEntity o set o.attempts = o.attempts + 1 where o.id = :id")
    int countFailure(@Param("id") UUID id);

    /** Uses the code once: 0 when another request consumed it first. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update EmailOtpEntity o set o.consumedAt = :now where o.id = :id and o.consumedAt is null")
    int consume(@Param("id") UUID id, @Param("now") Instant now);
}
