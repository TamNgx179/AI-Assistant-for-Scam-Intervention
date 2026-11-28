package com.scamintervention.platform.features.transfer;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import com.scamintervention.platform.common.outbox.OutboxWriter;
import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.VerificationProperties;
import com.scamintervention.platform.features.ai.AiResult;
import com.scamintervention.platform.features.ai.AiRiskPort;
import com.scamintervention.platform.features.ai.ConverseQuery;
import com.scamintervention.platform.features.ai.ConverseReply;
import com.scamintervention.platform.features.transfer.dto.TransferResponse;
import com.scamintervention.platform.features.transfer.schema.InterventionRepository;
import com.scamintervention.platform.features.transfer.schema.TransferEntity;
import com.scamintervention.platform.features.transfer.schema.TransferRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Claims and finalizes turns in short transactions. AI calls never hold a connection or row lock. */
@Service
@Profile("api")
class InterventionService {
    private static final Logger log = LoggerFactory.getLogger(InterventionService.class);
    private final InterventionRepository dialogues;
    private final TransferRepository transfers;
    private final TransferViews views;
    private final AiRiskPort ai;
    private final TransactionTemplate transaction;
    private final RedisRateLimiter limiter;
    private final OutboxWriter outbox;
    private final JsonMapper json;
    private final VerificationProperties.Dialogue policy;

    InterventionService(InterventionRepository dialogues, TransferRepository transfers, TransferViews views,
            AiRiskPort ai, TransactionTemplate transaction, RedisRateLimiter limiter, OutboxWriter outbox,
            JsonMapper json, VerificationProperties properties) {
        this.dialogues = dialogues;
        this.transfers = transfers;
        this.views = views;
        this.ai = ai;
        this.transaction = transaction;
        this.limiter = limiter;
        this.outbox = outbox;
        this.json = json;
        this.policy = properties.transfer();
    }

    private record Claim(UUID token, String answer, String replay, String mode) {
        @Override public String toString() { return "DialogueClaim[redacted]"; }
    }

    TransferResponse answer(UUID userId, UUID id, int seq, String rawAnswer) {
        String answer = rawAnswer == null ? "" : rawAnswer.strip();
        if (answer.isEmpty() || answer.length() > 500) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Answer must contain 1 to 500 characters.");
        }
        // Resolve ownership before consuming a quota or looking up private dialogue state.
        owned(id, userId, false);
        var limit = limiter.check("answers", userId.toString(), policy.answersPerUser(), Duration.ofMinutes(1));
        limit.retryAfter().ifPresent(wait -> { throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                "RATE_LIMITED", "Too many answers. Try again later.", wait); });
        Claim claim = transaction.execute(status -> claim(userId, id, seq, answer));
        if (claim.replay() != null) return json.readValue(claim.replay(), TransferResponse.class);
        if (claim.token() == null) return awaitResult(userId, id, seq);

        ConverseReply reply = null;
        if ("AI".equals(claim.mode()) && !limit.degraded()) {
            var result = ai.converse(new ConverseQuery(id.toString(), seq, dialogues.history(id, seq), claim.answer()));
            if (result instanceof AiResult.Ok<ConverseReply> ok) {
                reply = ok.value();
                if (reply instanceof ConverseReply.NextQuestion next
                        && (next.question().isBlank() || next.question().length() > 500)) reply = null;
            }
        }
        if (limit.degraded()) log.warn("redis_degraded feature=answers");
        ConverseReply finalReply = reply;
        return transaction.execute(status -> finish(userId, id, seq, claim.token(), finalReply));
    }

    private Claim claim(UUID user, UUID id, int seq, String answer) {
        TransferEntity transfer = owned(id, user, true);
        if (transfer.getStatus() != TransferTypes.Status.HELD) throw conflict("TRANSFER_STATE_CONFLICT");
        var state = dialogues.state(id);
        var turn = dialogues.turn(id, seq);
        // Only the most recently answered turn can be replayed.
        int lastAnswered = "CLOSED".equals(state.status()) ? state.seq() : state.seq() - 1;
        if (turn != null && turn.result() != null && seq == lastAnswered) {
            return new Claim(null, null, turn.result(), state.mode());
        }
        if ("CLOSED".equals(state.status())) throw conflict("INTERVENTION_CLOSED");
        if (seq != state.seq()) throw conflict("TURN_OUT_OF_ORDER").withProperty("expectedTurnSeq", state.seq());
        Instant now = Instant.now();
        UUID token = UUID.randomUUID();
        boolean won = dialogues.claim(id, seq, answer, token, now, now.minus(policy.turnReclaimAfter()));
        return new Claim(won ? token : null, turn.answer() == null ? answer : turn.answer(), null, state.mode());
    }

    private TransferResponse finish(UUID user, UUID id, int seq, UUID token, ConverseReply reply) {
        TransferEntity transfer = owned(id, user, true);
        var turn = dialogues.turn(id, seq);
        if (turn.result() != null) return json.readValue(turn.result(), TransferResponse.class);
        if (!token.equals(turn.claimId())) throw inProgress();
        var state = dialogues.state(id);
        if (transfer.getStatus() == TransferTypes.Status.HELD && "OPEN".equals(state.status())) {
            advance(id, seq, state, turn, reply);
        }
        TransferResponse result = views.of(transfer, user);
        if (!dialogues.complete(id, seq, token, json.writeValueAsString(result), Instant.now())) throw inProgress();
        return result;
    }

    private void advance(UUID id, int seq, InterventionRepository.State state,
            InterventionRepository.Turn turn, ConverseReply reply) {
        if ("AI".equals(state.mode()) && reply instanceof ConverseReply.Closed closed) {
            close(id, "AI", closed.recommendation().name(), "AI", state.scriptedAnswered());
            return;
        }
        if (seq >= policy.maxTurns()) {
            // A scripted second answer at the last permitted turn can still finish the fallback.
            int answered = state.scriptedAnswered() + ("SCRIPTED".equals(turn.source()) ? 1 : 0);
            if (answered >= 2) close(id, "SCRIPTED", null, "SCRIPTED_DONE", 2);
            else close(id, reply == null ? "SCRIPTED" : state.mode(), "UNSURE", "TURN_LIMIT", answered);
            return;
        }
        if ("AI".equals(state.mode()) && reply instanceof ConverseReply.NextQuestion next) {
            dialogues.next(id, seq + 1, next.question(), "AI", state.scriptedAnswered());
            return;
        }
        int answered = state.scriptedAnswered() + ("SCRIPTED".equals(turn.source()) ? 1 : 0);
        if (answered >= 2) close(id, "SCRIPTED", null, "SCRIPTED_DONE", answered);
        else dialogues.next(id, seq + 1, answered == 0 ? ScriptedQuestions.FIRST : ScriptedQuestions.SECOND,
                "SCRIPTED", answered);
    }

    void closeForFinalTransfer(UUID id) {
        var state = dialogues.state(id);
        if (state != null && "OPEN".equals(state.status())) {
            close(id, state.mode(), state.recommendation(), "TRANSFER_FINAL", state.scriptedAnswered());
        }
    }

    private void close(UUID id, String mode, String recommendation, String reason, int answered) {
        dialogues.close(id, mode, recommendation, reason, answered, Instant.now());
        var payload = new java.util.LinkedHashMap<String, Object>();
        payload.put("transferId", id);
        payload.put("mode", mode);
        payload.put("recommendation", recommendation);
        payload.put("closeReason", reason);
        outbox.append(UUID.randomUUID(), "intervention.closed", "intervention.closed", payload, 1);
    }

    private TransferResponse awaitResult(UUID user, UUID id, int seq) {
        long deadline = System.nanoTime() + policy.duplicateAnswerWait().toNanos();
        while (System.nanoTime() < deadline) {
            var turn = dialogues.turn(id, seq);
            if (turn != null && turn.result() != null) return json.readValue(turn.result(), TransferResponse.class);
            try { Thread.sleep(25); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
        }
        throw inProgress();
    }

    TransferEntity owned(UUID id, UUID user, boolean lock) {
        return (lock ? transfers.lockById(id) : transfers.findById(id)).filter(t -> user.equals(t.getUserId()))
                .orElseThrow(TransferViews::notFound);
    }

    private static ApiException conflict(String code) {
        return new ApiException(HttpStatus.CONFLICT, code, "The transfer verification state has changed.");
    }

    private static ApiException inProgress() {
        return new ApiException(HttpStatus.CONFLICT, "TURN_IN_PROGRESS", "This answer is being processed.", Duration.ofSeconds(1));
    }
}
