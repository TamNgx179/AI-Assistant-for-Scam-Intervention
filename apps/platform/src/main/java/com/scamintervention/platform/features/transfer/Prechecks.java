package com.scamintervention.platform.features.transfer;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code transfer_precheck} table (P29, docs/spec.md rules 74-77): the server's own record that a
 * WARN / HIGH precheck happened and how its check with the assistant went. Reason codes and masked text
 * only, never an amount, a name or an account number in the check part.
 */
@Component
@Profile("api")
class Prechecks {

    /** What the check concluded (P29 addendum); null while questions remain. */
    enum Verdict {
        RED_FLAG,
        UNSURE,
        OK
    }

    /** What a precheck id brings to a new transfer (single use). */
    enum Outcome {
        /** Unknown, another user's, used, expired, another recipient or amount, or the check is not finished. */
        NONE,
        /** Finished without a red flag (OK or UNSURE). */
        PASSED,
        /** Finished with at least one red-flag answer. */
        RED_FLAG
    }

    /**
     * One check question: id, text, the answer that is a red flag (YES / NO), the user's answer
     * (YES / NO / UNSURE, null while pending), the typed text (masked, null after a button) and the
     * bridge shown before the next question (may be empty).
     */
    record Turn(String id, String q, String flag, String a, String t, String b) {

        Turn answered(String answer, String typed) {
            return new Turn(id, q, flag, answer, typed, b);
        }

        Turn withBridge(String bridge) {
            return new Turn(id, q, flag, a, t, bridge);
        }
    }

    record Stored(UUID id, UUID recipientId, long amountMinor, String level, List<String> topReasons, List<String> signals,
            List<Turn> turns, int exchanges, Verdict verdict, Instant expiresAt, Instant usedAt) {

        boolean open(Instant now) {
            return usedAt == null && expiresAt.isAfter(now);
        }
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper json;

    Prechecks(NamedParameterJdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    UUID open(UUID userId, UUID recipientId, long amountMinor, RiskScorecard.Result result, Instant now, Duration ttl) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into transfer_precheck (id, user_id, recipient_id, amount_minor, level, score, signals, top_reasons,
                                               created_at, expires_at)
                values (:id, :user, :recipient, :amount, :level, :score, :signals, :reasons, :now, :expires)""",
                new MapSqlParameterSource("id", id).addValue("user", userId).addValue("recipient", recipientId)
                        .addValue("amount", amountMinor).addValue("level", result.level().name())
                        .addValue("score", Math.round(result.score() * 10_000) / 10_000.0)
                        .addValue("signals", String.join(",", result.signals()))
                        .addValue("reasons", String.join(",", result.topReasons()))
                        .addValue("now", Timestamp.from(now)).addValue("expires", Timestamp.from(now.plus(ttl))));
        return id;
    }

    /** The caller's precheck, or empty when it does not exist or is another user's (both look the same). */
    Optional<Stored> find(UUID id, UUID userId) {
        return jdbc.query("""
                select id, recipient_id, amount_minor, level, top_reasons, signals, messages::text as turns, exchanges, verdict,
                       expires_at, used_at
                from transfer_precheck where id = :id and user_id = :user""",
                new MapSqlParameterSource("id", id).addValue("user", userId), (rs, i) -> new Stored(
                        rs.getObject("id", UUID.class), rs.getObject("recipient_id", UUID.class), rs.getLong("amount_minor"),
                        rs.getString("level"), codes(rs.getString("top_reasons")), codes(rs.getString("signals")),
                        List.of(json.readValue(rs.getString("turns"), Turn[].class)), rs.getInt("exchanges"),
                        rs.getString("verdict") == null ? null : Verdict.valueOf(rs.getString("verdict")),
                        rs.getTimestamp("expires_at").toInstant(),
                        rs.getTimestamp("used_at") == null ? null : rs.getTimestamp("used_at").toInstant()))
                .stream().findFirst();
    }

    /**
     * Saves the check while the precheck is open and nobody saved since it was read ({@code expectedExchanges}):
     * false when it was used, expired or changed meanwhile.
     */
    boolean saveCheck(UUID id, UUID userId, List<Turn> turns, int exchanges, Verdict verdict, int expectedExchanges,
            int expectedTurns, Instant now) {
        return jdbc.update("""
                update transfer_precheck set messages = cast(:turns as jsonb), exchanges = :exchanges, verdict = :verdict
                where id = :id and user_id = :user and used_at is null and expires_at > :now and verdict is null
                  and exchanges = :expected and jsonb_array_length(messages) = :expectedTurns""",
                new MapSqlParameterSource("id", id).addValue("user", userId).addValue("now", Timestamp.from(now))
                        .addValue("turns", json.writeValueAsString(turns)).addValue("exchanges", exchanges)
                        .addValue("verdict", verdict == null ? null : verdict.name()).addValue("expected", expectedExchanges)
                        .addValue("expectedTurns", expectedTurns)) == 1;
    }

    /**
     * Marks the caller's precheck used by {@code transferId} (single use, docs/spec.md rule 76) and says
     * what it brings: the check finished for the same recipient and amount, unexpired, with or without a
     * red flag. Another user's, a used or an unknown precheck changes nothing and brings nothing.
     */
    Outcome consume(UUID id, UUID userId, UUID recipientId, long amountMinor, UUID transferId, Instant now) {
        List<String> verdict = jdbc.query("""
                update transfer_precheck set used_at = :now, used_by = :transfer
                where id = :id and user_id = :user and used_at is null
                returning case when recipient_id = :recipient and amount_minor = :amount and expires_at > :now
                               then coalesce(verdict, 'NONE') else 'NONE' end""",
                new MapSqlParameterSource("id", id).addValue("user", userId).addValue("now", Timestamp.from(now))
                        .addValue("transfer", transferId).addValue("recipient", recipientId).addValue("amount", amountMinor),
                (rs, i) -> rs.getString(1));
        if (verdict.isEmpty()) {
            return Outcome.NONE;
        }
        return switch (verdict.get(0)) {
            case "RED_FLAG" -> Outcome.RED_FLAG;
            case "UNSURE", "OK" -> Outcome.PASSED;
            default -> Outcome.NONE;
        };
    }

    private static List<String> codes(String joined) {
        return joined == null || joined.isBlank() ? List.of() : Arrays.asList(joined.split(","));
    }
}
