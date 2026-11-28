package com.scamintervention.platform.common.outbox;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OutboxRepository extends JpaRepository<OutboxEventEntity, Long> {

    /**
     * Locks up to {@code limit} due PENDING rows in id order. Rows another publisher already holds
     * are skipped, so two publishers never send the same row at the same time.
     */
    @Query(value = """
            SELECT * FROM outbox_event
            WHERE status = 'PENDING' AND next_attempt_at <= :now
            ORDER BY id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEventEntity> lockDue(Instant now, int limit);

    @Query(value = "SELECT count(*) FROM outbox_event WHERE status = 'PENDING'", nativeQuery = true)
    long countPending();

    @Query(value = "SELECT min(created_at) FROM outbox_event WHERE status = 'PENDING'", nativeQuery = true)
    Optional<Instant> oldestPendingCreatedAt();

    Optional<OutboxEventEntity> findByEventId(UUID eventId);
}
