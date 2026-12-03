package com.scamintervention.platform.features.transfer.schema;

import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface TransferRepository extends JpaRepository<TransferEntity, UUID> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from TransferEntity t where t.id = :id")
    Optional<TransferEntity> lockById(@Param("id") UUID id);

    Optional<TransferEntity> findByUserIdAndIdempotencyKey(UUID userId, UUID idempotencyKey);

    /** True when the sender already has a RELEASED transfer to this recipient ("familiar"). */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM transfer
                           WHERE user_id = :userId AND recipient_id = :recipientId AND status = 'RELEASED')
            """, nativeQuery = true)
    boolean hasReleasedTo(UUID userId, UUID recipientId);

    /**
     * P29 rapid_repeat_new_payee: recipients other than {@code excluding} that the sender first
     * sent to (any status) at or after {@code since}.
     */
    @Query(value = """
            SELECT count(*) FROM (SELECT recipient_id FROM transfer
                                  WHERE user_id = :userId AND recipient_id <> :excluding
                                  GROUP BY recipient_id HAVING min(created_at) >= :since) recent
            """, nativeQuery = true)
    long newRecipientsSince(UUID userId, UUID excluding, Instant since);

    /** Median amount of the sender's last {@code size} released transfers, or null without any. */
    @Query(value = """
            SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY amount_minor)
            FROM (SELECT amount_minor FROM transfer
                  WHERE user_id = :userId AND status = 'RELEASED'
                  ORDER BY released_at DESC LIMIT :size) recent
            """, nativeQuery = true)
    Double medianOfRecentReleased(UUID userId, int size);

    /**
     * The caller's history: everything they sent, plus what they received once released, newest
     * first, strictly older than the cursor ({@code createdAt}, {@code id}).
     */
    @Query(value = """
            SELECT * FROM transfer
            WHERE (user_id = :userId OR (recipient_id = :userId AND status = 'RELEASED'))
              AND (CAST(:beforeAt AS timestamptz) IS NULL
                   OR (created_at, id) < (CAST(:beforeAt AS timestamptz), CAST(:beforeId AS uuid)))
            ORDER BY created_at DESC, id DESC
            LIMIT :limit
            """, nativeQuery = true)
    List<TransferEntity> history(UUID userId, Instant beforeAt, UUID beforeId, int limit);

    /** Same as {@link #history} but only transfers between the user and {@code peerId} (P18). */
    @Query(value = """
            SELECT * FROM transfer
            WHERE ((user_id = :userId AND recipient_id = :peerId)
                   OR (user_id = :peerId AND recipient_id = :userId AND status = 'RELEASED'))
              AND (CAST(:beforeAt AS timestamptz) IS NULL
                   OR (created_at, id) < (CAST(:beforeAt AS timestamptz), CAST(:beforeId AS uuid)))
            ORDER BY created_at DESC, id DESC
            LIMIT :limit
            """, nativeQuery = true)
    List<TransferEntity> historyWith(UUID userId, UUID peerId, Instant beforeAt, UUID beforeId, int limit);
}
