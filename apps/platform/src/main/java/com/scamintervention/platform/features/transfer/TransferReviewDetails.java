package com.scamintervention.platform.features.transfer;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Staff detail read port. Explicit safe fields, no row lock and no business mutation. */
@Service
@Profile("api")
public class TransferReviewDetails {
    private final JdbcTemplate jdbc;
    public TransferReviewDetails(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Current(UUID id, long version, String status, String holdMode, String holdReason,
            Instant expiresAt, Instant releasedAt, String note) {
        @Override public String toString() { return "TransferReviewCurrent[id=" + id + "]"; }
    }
    public record State(String status, String mode, String recommendation, String closeReason, Instant closedAt) { }
    public record Turn(int seq, String question, String questionSource, String answer, Instant answeredAt) {
        @Override public String toString() { return "ReviewTurn[seq=" + seq + "]"; }
    }
    public record Detail(Current current, State intervention, List<Turn> transcript) {
        @Override public String toString() { return "TransferReviewDetail[redacted]"; }
    }

    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Detail get(UUID id) {
        var current = jdbc.query("""
                select id,version,status,hold_mode,hold_reason,expires_at,released_at,note
                from transfer where id=?
                """, (rs,n) -> new Current(id, rs.getLong("version"), rs.getString("status"),
                rs.getString("hold_mode"), rs.getString("hold_reason"), instant(rs,"expires_at"),
                instant(rs,"released_at"), rs.getString("note")), id);
        if (current.isEmpty()) return null;
        var states = jdbc.query("""
                select status,mode,recommendation,close_reason,closed_at from intervention where transfer_id=?
                """, (rs,n) -> new State(rs.getString("status"), rs.getString("mode"), rs.getString("recommendation"),
                rs.getString("close_reason"), instant(rs,"closed_at")), id);
        var turns = jdbc.query("""
                select seq,question,source,case when completed_at is not null then answer end as answer,completed_at
                from dialogue_turn where transfer_id=? order by seq limit 6
                """, (rs,n) -> new Turn(rs.getInt("seq"), rs.getString("question"), rs.getString("source"),
                rs.getString("answer"), instant(rs,"completed_at")), id);
        return new Detail(current.getFirst(), states.isEmpty() ? null : states.getFirst(), List.copyOf(turns));
    }
    private static Instant instant(ResultSet rs, String name) throws SQLException {
        Timestamp value = rs.getTimestamp(name);
        return value == null ? null : value.toInstant();
    }
}
