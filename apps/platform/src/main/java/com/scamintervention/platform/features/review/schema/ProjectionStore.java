package com.scamintervention.platform.features.review.schema;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import com.scamintervention.platform.features.transfer.TransferSnapshots.Snapshot;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Called only inside the projection transaction, after acquiring the authoritative parent lock. */
@Repository
public class ProjectionStore {
    public static final String CONSUMER = "worker.read-model";
    private final JdbcTemplate jdbc;
    public ProjectionStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void boundedWait() {
        jdbc.execute("SET LOCAL lock_timeout = '200ms'");
        jdbc.execute("SET LOCAL statement_timeout = '2s'");
    }

    public boolean claim(UUID event) {
        return jdbc.update("insert into processed_event(event_id,consumer) values (?,?) on conflict do nothing",
                event, CONSUMER) == 1;
    }

    public void merge(Snapshot s, Instant eventTime) {
        jdbc.update("""
                insert into review_transfer_view
                (transfer_id,transfer_version,sender_id,recipient_id,amount_minor,status,lane,risk_level,
                 hold_reason,created_at,expires_at,released_at,intervention_status,intervention_mode,
                 recommendation,close_reason,closed_at,last_event_at)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) on conflict (transfer_id) do nothing
                """, s.id(),s.version(),s.senderId(),s.recipientId(),s.amountMinor(),s.status(),s.lane(),
                s.riskLevel(),s.holdReason(),ts(s.createdAt()),ts(s.expiresAt()),ts(s.releasedAt()),
                s.interventionStatus(),s.interventionMode(),s.recommendation(),s.closeReason(),ts(s.closedAt()),ts(eventTime));
        jdbc.update("""
                update review_transfer_view set transfer_version=?,sender_id=?,recipient_id=?,amount_minor=?,
                status=?,lane=?,risk_level=?,hold_reason=?,expires_at=?,released_at=?
                where transfer_id=? and transfer_version < ?
                """, s.version(),s.senderId(),s.recipientId(),s.amountMinor(),s.status(),s.lane(),s.riskLevel(),
                s.holdReason(),ts(s.expiresAt()),ts(s.releasedAt()),s.id(),s.version());
        // Dialogue closes without incrementing transfer.version. Never reopen on stale delivery.
        jdbc.update("""
                update review_transfer_view set intervention_status=?,intervention_mode=?,recommendation=?,
                close_reason=?,closed_at=?
                where transfer_id=? and (intervention_status is null or
                    (closed_at is null and ?::timestamptz is not null) or closed_at < ?)
                """, s.interventionStatus(),s.interventionMode(),s.recommendation(),s.closeReason(),ts(s.closedAt()),
                s.id(),ts(s.closedAt()),ts(s.closedAt()));
        jdbc.update("""
                update review_transfer_view set sender_id=case when ?::uuid is null then null else sender_id end,
                recipient_id=case when ?::uuid is null then null else recipient_id end,
                last_event_at=greatest(last_event_at,?) where transfer_id=?
                """, s.senderId(),s.recipientId(),ts(eventTime),s.id());
    }

    private static Timestamp ts(Instant value) { return value == null ? null : Timestamp.from(value); }
}
