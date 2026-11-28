package com.scamintervention.platform.features.transfer;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A privacy-limited read port. The parent lock makes transfer and dialogue one consistent snapshot. */
@Service
public class TransferSnapshots {
    private final JdbcTemplate jdbc;
    TransferSnapshots(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Snapshot(UUID id, long version, UUID senderId, UUID recipientId, long amountMinor,
            String status, String lane, String riskLevel, String holdReason, Instant createdAt,
            Instant expiresAt, Instant releasedAt, String interventionStatus, String interventionMode,
            String recommendation, String closeReason, Instant closedAt) { }

    @Transactional(propagation = Propagation.MANDATORY)
    public Snapshot locked(UUID id) {
        // Acquire the same parent lock as lifecycle/dialogue writers BEFORE reading the joined snapshot.
        var found = jdbc.query("select id from transfer where id=? for update", (rs,n) -> rs.getObject(1,UUID.class), id);
        if (found.isEmpty()) return null;
        return jdbc.query("""
                select t.*, i.status as i_status, i.mode as i_mode, i.recommendation,
                       i.close_reason, i.closed_at
                from transfer t left join intervention i on i.transfer_id=t.id where t.id=?
                """, (rs,n) -> new Snapshot(id, rs.getLong("version"), rs.getObject("user_id",UUID.class),
                rs.getObject("recipient_id",UUID.class), rs.getLong("amount_minor"), rs.getString("status"),
                rs.getString("lane"), rs.getString("risk_level"), rs.getString("hold_reason"), instant(rs,"created_at"),
                instant(rs,"expires_at"), instant(rs,"released_at"), rs.getString("i_status"), rs.getString("i_mode"),
                rs.getString("recommendation"), rs.getString("close_reason"), instant(rs,"closed_at")), id).getFirst();
    }

    private static Instant instant(ResultSet rs, String key) throws SQLException {
        Timestamp value = rs.getTimestamp(key);
        return value == null ? null : value.toInstant();
    }
}
