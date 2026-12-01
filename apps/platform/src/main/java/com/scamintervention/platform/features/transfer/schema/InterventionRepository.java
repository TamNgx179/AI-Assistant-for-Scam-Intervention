package com.scamintervention.platform.features.transfer.schema;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.scamintervention.platform.features.ai.PastTurn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Small bounded dialogue state. The caller holds the parent transfer lock for mutations. */
@Repository
public class InterventionRepository {
    private final JdbcTemplate jdbc;
    public InterventionRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record State(String status, String mode, int seq, int scriptedAnswered, String recommendation,
            String closeReason) { }
    public record Turn(int seq, String question, String source, String answer, UUID claimId,
            Instant claimedAt, String result) {
        @Override public String toString() { return "DialogueTurn[seq=" + seq + "]"; }
    }

    public void open(TransferEntity transfer) {
        jdbc.update("insert into intervention(transfer_id,status,mode,turn_seq,created_at) values (?,'OPEN',?,1,?)",
                transfer.getId(), transfer.getHoldMode().name(), Timestamp.from(transfer.getDecidedAt()));
        addTurn(transfer.getId(), 1, transfer.getFirstQuestion(), transfer.getHoldMode().name());
    }

    public State state(UUID id) {
        return jdbc.query("select * from intervention where transfer_id = ?", (rs, n) -> new State(
                rs.getString("status"), rs.getString("mode"), rs.getInt("turn_seq"), rs.getInt("scripted_answered"),
                rs.getString("recommendation"), rs.getString("close_reason")), id).stream().findFirst().orElse(null);
    }

    public Turn turn(UUID id, int seq) {
        return jdbc.query("select * from dialogue_turn where transfer_id = ? and seq = ?", (rs, n) -> {
            Timestamp claimed = rs.getTimestamp("claimed_at");
            return new Turn(seq, rs.getString("question"), rs.getString("source"), rs.getString("answer"),
                    rs.getObject("claim_id", UUID.class), claimed == null ? null : claimed.toInstant(), rs.getString("result"));
        }, id, seq).stream().findFirst().orElse(null);
    }

    public List<PastTurn> history(UUID id, int beforeSeq) {
        return jdbc.query("select seq,question,answer from dialogue_turn where transfer_id = ? "
                + "and seq < ? and completed_at is not null order by seq", (rs, n) ->
                new PastTurn(rs.getInt("seq"), rs.getString("question"), rs.getString("answer")), id, beforeSeq);
    }

    /**
     * P21: turns that have an answer, oldest first, up to {@code throughSeq}. Unlike {@link #history}
     * it includes a turn whose answer is being processed, so the response to an answer already shows it.
     */
    public List<PastTurn> answered(UUID id, int throughSeq) {
        return jdbc.query("select seq,question,answer from dialogue_turn where transfer_id = ? "
                + "and seq <= ? and answer is not null order by seq", (rs, n) ->
                new PastTurn(rs.getInt("seq"), rs.getString("question"), rs.getString("answer")), id, throughSeq);
    }

    public boolean claim(UUID id, int seq, String answer, UUID claim, Instant now, Instant reclaimBefore) {
        return jdbc.update("update dialogue_turn set answer = coalesce(answer, ?), claim_id = ?, claimed_at = ? "
                + "where transfer_id = ? and seq = ? and completed_at is null "
                + "and (answer is null or claimed_at < ?)", answer, claim, Timestamp.from(now), id, seq,
                Timestamp.from(reclaimBefore)) == 1;
    }

    public void next(UUID id, int seq, String question, String mode, int scriptedAnswered) {
        jdbc.update("update intervention set turn_seq = ?, mode = ?, scripted_answered = ? where transfer_id = ?",
                seq, mode, scriptedAnswered, id);
        addTurn(id, seq, question, mode);
    }

    private void addTurn(UUID id, int seq, String question, String source) {
        jdbc.update("insert into dialogue_turn(transfer_id,seq,question,source) values (?,?,?,?)", id, seq, question, source);
    }

    public void close(UUID id, String mode, String recommendation, String reason, int scriptedAnswered, Instant now) {
        jdbc.update("update intervention set status = 'CLOSED', mode = ?, recommendation = ?, close_reason = ?, "
                + "scripted_answered = ?, closed_at = ? where transfer_id = ? and status = 'OPEN'", mode,
                recommendation, reason, scriptedAnswered, Timestamp.from(now), id);
    }

    public boolean complete(UUID id, int seq, UUID claim, String result, Instant now) {
        return jdbc.update("update dialogue_turn set result = ?::jsonb, completed_at = ? "
                + "where transfer_id = ? and seq = ? and claim_id = ? and completed_at is null",
                result, Timestamp.from(now), id, seq, claim) == 1;
    }
}
