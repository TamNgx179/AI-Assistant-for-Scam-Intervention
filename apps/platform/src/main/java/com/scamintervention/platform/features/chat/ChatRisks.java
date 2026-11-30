package com.scamintervention.platform.features.chat;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.scamintervention.platform.features.ai.RiskLevel;

/**
 * Read side of the chat analysis for other features (P18): the latest stored risk of the chat
 * between {@code protectedUser} and {@code peer}, as seen for {@code protectedUser}. Absent when the
 * pair never chatted, scanning was off, or every analysis failed: that adds nothing to a decision.
 */
@Component
public class ChatRisks {

    /** {@code analyzedAt} lets callers decide how long a MEDIUM result still counts. */
    public record Risk(RiskLevel level, Instant analyzedAt) {
    }

    private final JdbcTemplate jdbc;

    ChatRisks(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Risk> riskFor(UUID protectedUser, UUID peer) {
        if (protectedUser == null || peer == null || protectedUser.equals(peer)) {
            return Optional.empty();
        }
        // Same order as PostgreSQL's uuid comparison (unsigned bytes = lowercase hex text).
        UUID low = protectedUser.toString().compareTo(peer.toString()) < 0 ? protectedUser : peer;
        UUID high = low.equals(protectedUser) ? peer : protectedUser;
        return jdbc.query("""
                select r.level, r.analyzed_at from chat_risk r
                join conversation c on c.id = r.conversation_id
                where c.user_low = ? and c.user_high = ? and r.protected_user_id = ?""",
                rs -> rs.next()
                        ? Optional.of(new Risk(RiskLevel.valueOf(rs.getString(1)), rs.getTimestamp(2).toInstant()))
                        : Optional.<Risk>empty(),
                low, high, protectedUser);
    }
}
