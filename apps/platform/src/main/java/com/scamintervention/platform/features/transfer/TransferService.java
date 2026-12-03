package com.scamintervention.platform.features.transfer;

import com.scamintervention.platform.features.auth.TransferPins;
import com.scamintervention.platform.features.transfer.schema.InterventionRepository;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.ai.AiResult;
import com.scamintervention.platform.features.ai.AiRiskPort;
import com.scamintervention.platform.features.ai.AssessQuery;
import com.scamintervention.platform.features.ai.Assessment;
import com.scamintervention.platform.features.ai.ConfirmSignals;
import com.scamintervention.platform.features.ai.RiskLevel;
import com.scamintervention.platform.features.auth.AccountDirectory;
import com.scamintervention.platform.features.auth.Wallets;
import com.scamintervention.platform.features.chat.ChatRisks;
import com.scamintervention.platform.features.featureflag.Feature;
import com.scamintervention.platform.features.featureflag.FeatureFlags;
import com.scamintervention.platform.features.session.SessionScores;
import com.scamintervention.platform.features.transfer.TransferTypes.HoldMode;
import com.scamintervention.platform.features.transfer.TransferTypes.HoldReason;
import com.scamintervention.platform.features.transfer.TransferTypes.Lane;
import com.scamintervention.platform.features.transfer.TransferTypes.Status;
import com.scamintervention.platform.features.transfer.dto.CreateTransferRequest;
import com.scamintervention.platform.features.transfer.dto.PrecheckDtos;
import com.scamintervention.platform.features.transfer.dto.SignalsDto;
import com.scamintervention.platform.features.transfer.dto.TransferResponse;
import com.scamintervention.platform.features.transfer.schema.LedgerEntryEntity;
import com.scamintervention.platform.features.transfer.schema.LedgerEntryRepository;
import com.scamintervention.platform.features.transfer.schema.TransferEntity;
import com.scamintervention.platform.features.transfer.schema.TransferRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Creates transfers (docs/spec.md rules 1–8, P12 spec). The decision is the platform's: fixed rules
 * first, the AI's Assess only in the grey lane, and every failure of the AI or of Redis ends in
 * HELD, never RELEASED. Money moves only in the transaction that marks a transfer RELEASED.
 */
@Service
@Profile("api")
class TransferService {

    private static final Logger log = LoggerFactory.getLogger(TransferService.class);
    /** Asked when the AI cannot ask (P14 continues with the platform's own questions). */
    static final String SCRIPTED_FIRST_QUESTION =
            "Có ai đang hướng dẫn hoặc hối thúc bạn thực hiện giao dịch này không, ví dụ qua điện thoại hay tin nhắn?";
    private static final Duration RATE_WINDOW = Duration.ofMinutes(1);
    private static final Duration DUPLICATE_WAIT = Duration.ofSeconds(3);

    /** What the controller answers: 201 for a new transfer, 200 for a replay of the same key. */
    record Created(TransferResponse body, boolean fresh) {
    }

    /** A decision for an ASSESSING / new transfer. */
    private record Decision(Status status, String riskLevel, HoldReason reason, HoldMode mode, String question) {

        static Decision released(String riskLevel) {
            return new Decision(Status.RELEASED, riskLevel, null, null, null);
        }

        static Decision held(String riskLevel, HoldReason reason, HoldMode mode, String question) {
            return new Decision(Status.HELD, riskLevel, reason, mode, question);
        }
    }

    /** Thrown inside a transaction to roll it back when the sender's money ran out meanwhile. */
    private static final class InsufficientDuringRelease extends RuntimeException {
        InsufficientDuringRelease() {
            super(null, null, false, false);
        }
    }

    private final TransferRepository transfers;
    private final LedgerEntryRepository ledger;
    private final Wallets wallets;
    private final AccountDirectory accounts;
    private final AiRiskPort ai;
    private final TransferCaches caches;
    private final TransferEvents events;
    private final TransferViews views;
    private final RedisRateLimiter rateLimiter;
    private final SessionScores sessionScores;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final AppProperties.Transfer config;
    private final MeterRegistry meters;
    private final Clock clock;
    private final ChatRisks chatRisks;
    private final java.time.Duration chatMediumFreshFor;
    private final TransferPins pins;
    private final InterventionRepository interventions;
    private final FeatureFlags features;
    private final Prechecks prechecks;
    private final AppProperties.RiskScore risk;

    @Autowired
    TransferService(TransferRepository transfers, LedgerEntryRepository ledger, Wallets wallets, AccountDirectory accounts,
            AiRiskPort ai, TransferCaches caches, TransferEvents events, TransferViews views, RedisRateLimiter rateLimiter,
            SessionScores sessionScores, TransactionTemplate transaction, JsonMapper json, AppProperties properties, MeterRegistry meters,
            TransferPins pins,
            InterventionRepository interventions, ChatRisks chatRisks, FeatureFlags features, Prechecks prechecks) {
        this.prechecks = prechecks;
        this.risk = properties.riskScore();
        this.transfers = transfers;
        this.ledger = ledger;
        this.wallets = wallets;
        this.accounts = accounts;
        this.ai = ai;
        this.caches = caches;
        this.events = events;
        this.views = views;
        this.rateLimiter = rateLimiter;
        this.sessionScores = sessionScores;
        this.transaction = transaction;
        this.json = json;
        this.config = properties.transfer();
        this.meters = meters;
        this.clock = Clock.systemUTC();
        this.chatRisks = chatRisks;
        this.chatMediumFreshFor = properties.chat().mediumFreshFor();
        this.pins = pins;
        this.interventions = interventions;
        this.features = features;
    }

    Created create(UUID userId, String rawKey, CreateTransferRequest request) {
        // P28a rule 62: nothing is confirmed while the screen is shared, before the PIN is even checked.
        refuseWhileShared(request.signals());
        pins.verify(userId, request.pin());
        UUID key = parseKey(rawKey);
        long amount = request.amountMinor();
        checkAmount(amount);
        String note = request.note() == null || request.note().isBlank() ? null : request.note().strip();
        String hash = requestHash(request, note);

        Optional<TransferEntity> existing = transfers.findByUserIdAndIdempotencyKey(userId, key);
        if (existing.isPresent()) {
            return replay(existing.get(), hash, userId);
        }
        TransferCaches.Claim claim = caches.claim(userId, key);
        if (claim == TransferCaches.Claim.SEEN) {
            return awaitDuplicate(userId, key, hash);
        }
        try {
            return createNew(userId, key, hash, request, amount, note, claim == TransferCaches.Claim.REDIS_DOWN);
        } catch (DataIntegrityViolationException sameKeyRace) {
            // Redis did not see the other request (down or evicted): the unique index chose it.
            return transfers.findByUserIdAndIdempotencyKey(userId, key)
                    .map(winner -> replay(winner, hash, userId))
                    .orElseThrow(() -> sameKeyRace);
        } catch (ApiException refused) {
            if (claim == TransferCaches.Claim.FIRST) {
                caches.release(userId, key);
            }
            throw refused;
        }
    }

    /**
     * P28a (docs/spec.md rule 64): would this transfer be held? Same recipient, balance, baseline,
     * session and chat inputs as {@link #create}, but the AI is not asked and no PIN is needed. Pause
     * when the lane is red, or a session or chat signal would hold a grey one.
     * P29 (rules 71-77): also the risk score. A WARN or HIGH score pauses too and writes one
     * {@code transfer_precheck} row, whose id the assistant chat and the transfer refer to; NONE writes nothing.
     */
    PrecheckDtos.PrecheckResponse precheck(UUID userId, PrecheckDtos.PrecheckRequest request) {
        refuseWhileShared(request.signals());
        long amount = request.amountMinor();
        checkAmount(amount);
        rateLimiter.hit("transfer-precheck-user", userId.toString(), config.createPerUser() * 3, RATE_WINDOW).ifPresent(wait -> {
            log.info("rate_limited bucket=transfer-precheck-user");
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Try again later.", wait);
        });
        SessionScores.Score session = sessionScore(userId, request.sessionId(), false);
        AccountDirectory.Account recipient = resolveRecipient(userId, request.recipient());
        long balance = wallets.balanceOf(userId).orElseThrow(TransferService::unauthorized);
        if (balance < amount) {
            throw insufficient();
        }
        if (!features.isEnabled(Feature.PAUSE_CHECK)) {
            return PrecheckDtos.PrecheckResponse.none();
        }
        boolean newRecipient = !transfers.hasReleasedTo(userId, recipient.id());
        Double baseline = caches.baseline(userId).orElse(null);
        boolean callSignal = features.isEnabled(Feature.SIGNAL_CALL);
        RiskRules.ChatEffect chat = chatEffect(userId, recipient.id());
        RiskRules.Verdict verdict = RiskRules.withChat(RiskRules.evaluate(newRecipient, amount, baseline,
                request.signals(), config, session), chat);
        RiskScorecard.Result score = score(userId, recipient.id(), newRecipient, amount, balance, request.signals());
        boolean hardPause = verdict.lane() == Lane.RED || verdict.session() == RiskRules.SessionEffect.HOLD || verdict.chatHold();
        boolean scored = score.level() != RiskScorecard.Level.NONE;
        log.info("transfer_precheck lane={} pause={} level={} score={} signals={} rules={}", verdict.lane(), hardPause || scored,
                score.level(), rounded(score.score()), score.signals(), verdict.fired());
        if (!hardPause && !scored) {
            return PrecheckDtos.PrecheckResponse.none().withScore("NONE", rounded(score.score()), List.of(), null);
        }
        PrecheckDtos.PrecheckResponse pause = PauseQuestions.pause(verdict, newRecipient, request.signals(), callSignal, chat,
                score.signals().contains("DRAINS_BALANCE"));
        if (!scored) {
            return pause.withScore("NONE", rounded(score.score()), List.of(), null);
        }
        UUID precheckId = prechecks.open(userId, recipient.id(), amount, score, clock.instant(), risk.precheckTtl());
        return pause.withScore(score.level().name(), rounded(score.score()), score.topReasons(), precheckId);
    }

    /** P29 (docs/spec.md rules 71-73): the risk score from what the server knows and the app's signals. */
    private RiskScorecard.Result score(UUID userId, UUID recipientId, boolean newRecipient, long amount, long balance,
            SignalsDto signals) {
        boolean rapid = newRecipient && transfers.newRecipientsSince(userId, recipientId,
                clock.instant().minus(risk.triggers().rapidWindow())) >= 1;
        return RiskScorecard.score(new RiskScorecard.Inputs(newRecipient, amount, balance, signals, rapid,
                features.isEnabled(Feature.SIGNAL_CALL), features.isEnabled(Feature.SIGNAL_SCREEN_CAPTURE)), risk);
    }

    private static double rounded(double score) {
        return Math.round(score * 100) / 100.0;
    }

    /**
     * P29 (docs/spec.md rule 75, addendum): HIGH holds; WARN holds unless the assistant's check for this
     * precheck finished without a red flag (a red flag holds as RISK_SCORE_WARN, logged ASSISTANT_RED_FLAG);
     * NONE (null) leaves the decision to the lanes.
     */
    private static Decision scoreHold(RiskScorecard.Result score, Prechecks.Outcome check) {
        return switch (score.level()) {
            case HIGH -> Decision.held(null, HoldReason.RISK_SCORE_HIGH, HoldMode.SCRIPTED, SCRIPTED_FIRST_QUESTION);
            case WARN -> check == Prechecks.Outcome.PASSED ? null
                    : Decision.held(null, HoldReason.RISK_SCORE_WARN, HoldMode.SCRIPTED, SCRIPTED_FIRST_QUESTION);
            case NONE -> null;
        };
    }

    /** docs/spec.md rule 62 (P28a): 409 while the app reports a shared or recorded screen. */
    private void refuseWhileShared(SignalsDto signals) {
        if (Boolean.TRUE.equals(signals.screenCaptured()) && features.isEnabled(Feature.SIGNAL_SCREEN_CAPTURE)) {
            log.info("transfer_refused reason=SCREEN_SHARED_AT_CONFIRM");
            throw new ApiException(HttpStatus.CONFLICT, "SCREEN_SHARED_AT_CONFIRM",
                    "Transfers are paused while the screen is being shared or recorded.");
        }
    }

    private void checkAmount(long amount) {
        if (amount < config.minAmountMinor() || amount > config.maxAmountMinor()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "AMOUNT_OUT_OF_RANGE",
                    "The amount must be between " + config.minAmountMinor() + " and " + config.maxAmountMinor() + " dong.")
                    .withProperty("minAmountMinor", config.minAmountMinor())
                    .withProperty("maxAmountMinor", config.maxAmountMinor());
        }
    }

    private Created createNew(UUID userId, UUID key, String hash, CreateTransferRequest request, long amount, String note,
            boolean redisDown) {
        rateLimiter.hit("transfer-create-user", userId.toString(), config.createPerUser(), RATE_WINDOW).ifPresent(wait -> {
            log.info("rate_limited bucket=transfer-create-user");
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Try again later.", wait);
        });
        SessionScores.Score session = sessionScore(userId, request.sessionId(), redisDown);
        AccountDirectory.Account recipient = resolveRecipient(userId, request.recipient());
        long balance = wallets.balanceOf(userId).orElseThrow(TransferService::unauthorized);
        if (balance < amount) {
            throw insufficient();
        }
        boolean newRecipient = !transfers.hasReleasedTo(userId, recipient.id());
        Double baseline = caches.baseline(userId).orElse(null);
        SignalsDto signals = request.signals();
        RiskRules.Verdict verdict = RiskRules.withPause(RiskRules.withChat(
                RiskRules.evaluate(newRecipient, amount, baseline, signals, config, session),
                chatEffect(userId, recipient.id())), request.pauseAnswer());
        // P29 (docs/spec.md rule 75): the score is computed again here; what the app was told is not trusted.
        RiskScorecard.Result score = score(userId, recipient.id(), newRecipient, amount, balance, signals);
        String signalsJson = json.writeValueAsString(signals);
        Timer.Sample timing = Timer.start(meters);
        TransferEntity draft = new TransferEntity(userId, recipient.id(), recipient.accountNumber(), amount, note,
                verdict.lane(), signalsJson, key, hash, clock.instant());
        Prechecks.Outcome check = request.precheckId() == null ? Prechecks.Outcome.NONE
                : prechecks.consume(request.precheckId(), userId, recipient.id(), amount, draft.getId(), clock.instant());
        Decision byScore = scoreHold(score, check);
        log.info("transfer_scored id={} level={} score={} signals={} check={}", draft.getId(), score.level(),
                rounded(score.score()), score.signals(), check);
        Counter.builder("transfer_risk_score_total").tag("level", score.level().name())
                .description("Risk score level of new transfers").register(meters).increment();

        // Order (option A): hard rules, then the score, then the lanes as before.
        TransferEntity decided = switch (verdict.lane()) {
            case GREEN -> verdict.chatHold() ? decideNew(draft, chatHold())
                    : decideNew(draft, byScore != null ? byScore : Decision.released(null));
            case RED -> decideNew(draft, verdict.chatHold() ? chatHold() : verdict.session() == RiskRules.SessionEffect.RED
                    ? sessionHold(session) : Decision.held(null, HoldReason.RULES, HoldMode.SCRIPTED, SCRIPTED_FIRST_QUESTION));
            case GREY -> verdict.chatHold() ? decideNew(draft, chatHold()) : verdict.session() == RiskRules.SessionEffect.HOLD
                    ? decideNew(draft, sessionHold(session))
                    : byScore != null && !redisDown ? decideNew(draft, byScore)
                    : assessAndDecide(draft, newRecipient, verdict.amountVsBaseline(), signals, redisDown);
        };
        if (decided.getStatus() == Status.RELEASED) {
            caches.forgetBaseline(userId);
        }
        timing.stop(Timer.builder("transfer_decision_seconds").tag("lane", verdict.lane().name())
                .description("Time to decide a new transfer").register(meters));
        Counter.builder("transfer_decisions_total").tag("lane", verdict.lane().name())
                .tag("outcome", decided.getStatus().name()).register(meters).increment();
        List<String> codes = new java.util.ArrayList<>(verdict.fired());
        if (check == Prechecks.Outcome.RED_FLAG) {
            codes.add("ASSISTANT_RED_FLAG");
        }
        log.info("transfer_decided id={} lane={} status={} reason={} rules={}", decided.getId(), decided.getLane(),
                decided.getStatus(), decided.getHoldReason(), codes);
        long newBalance = wallets.balanceOf(userId).orElse(balance);
        return new Created(views.of(decided, userId).withBalance(newBalance), true);
    }

    /**
     * The score of the session named in the request. A session that is verifiably another user's
     * is refused with 404 (it must not be told apart from one that does not exist); one that is
     * gone, unscored or unreadable counts as "no session score" (docs/spec.md rule 31).
     */
    private SessionScores.Score sessionScore(UUID userId, UUID sessionId, boolean redisDown) {
        if (sessionId == null || redisDown) {
            return null;
        }
        return switch (sessionScores.lookup(userId, sessionId)) {
            case SessionScores.NotOwned notOwned -> throw new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND",
                    "Session not found or expired.");
            case SessionScores.NoScore noScore -> null;
            case SessionScores.Score score -> score;
        };
    }

    /** Hold caused by the sender's chat with the recipient (P18): scripted questions, as for rules. */
    private static Decision chatHold() {
        return Decision.held(null, HoldReason.CHAT_RISK, HoldMode.SCRIPTED, SCRIPTED_FIRST_QUESTION);
    }

    /** HIGH always counts; MEDIUM only while recent (app.chat.medium-fresh-for). */
    private RiskRules.ChatEffect chatEffect(UUID sender, UUID recipient) {
        try {
            return chatRisks.riskFor(sender, recipient).map(risk -> switch (risk.level()) {
                case HIGH -> RiskRules.ChatEffect.HIGH;
                case MEDIUM -> risk.analyzedAt().isAfter(clock.instant().minus(chatMediumFreshFor))
                        ? RiskRules.ChatEffect.MEDIUM : RiskRules.ChatEffect.NONE;
                default -> RiskRules.ChatEffect.NONE;
            }).orElse(RiskRules.ChatEffect.NONE);
        } catch (RuntimeException e) {
            // Reading the chat signal must never block a transfer; the other rules still apply.
            log.warn("chat_risk_read_failed error={}", e.getClass().getSimpleName());
            return RiskRules.ChatEffect.NONE;
        }
    }

    /** Hold caused by the session score: the AI's question when it gave one, the scripted one otherwise. */
    private static Decision sessionHold(SessionScores.Score session) {
        String question = session.firstQuestion().filter(q -> !q.isBlank()).orElse(null);
        return question == null
                ? Decision.held(session.level().name(), HoldReason.SESSION_RISK, HoldMode.SCRIPTED, SCRIPTED_FIRST_QUESTION)
                : Decision.held(session.level().name(), HoldReason.SESSION_RISK, HoldMode.AI, question);
    }

    /** Green / red: insert and decide in one transaction. */
    private TransferEntity decideNew(TransferEntity draft, Decision decision) {
        try {
            return transaction.execute(status -> apply(draft, decision));
        } catch (InsufficientDuringRelease e) {
            throw insufficient();
        }
    }

    /** Grey: record ASSESSING, ask the AI outside any transaction, then apply the answer. */
    private TransferEntity assessAndDecide(TransferEntity draft, boolean newRecipient, Double amountVsBaseline,
            SignalsDto signals, boolean redisDown) {
        TransferEntity assessing = transaction.execute(status -> transfers.saveAndFlush(draft));
        Decision decision;
        if (redisDown) {
            // Without Redis the AI quota cannot be checked and there is no session score: hold (rule 16).
            decision = Decision.held(null, HoldReason.REDIS_DEGRADED, HoldMode.SCRIPTED, SCRIPTED_FIRST_QUESTION);
        } else {
            AiResult<Assessment> answer = ai.assess(new AssessQuery(assessing.getId().toString(), assessing.getAmountMinor(),
                    newRecipient, amountVsBaseline, new ConfirmSignals(signals.msFromOpenToConfirm(),
                            signals.accountPasted(), signals.backgroundCount(), signals.confirmAttempts()),
                    assessing.getNote() == null ? "" : assessing.getNote()));
            decision = switch (answer) {
                case AiResult.Ok<Assessment> ok -> fromAssessment(ok.value());
                case AiResult.Fallback<Assessment> fallback -> {
                    Counter.builder("ai_fallback_total").tag("reason", fallback.reason().name())
                            .description("AI calls that ended in the platform's fallback").register(meters).increment();
                    yield Decision.held(null, HoldReason.AI_UNAVAILABLE, HoldMode.SCRIPTED, SCRIPTED_FIRST_QUESTION);
                }
            };
        }
        try {
            return transaction.execute(status -> {
                TransferEntity current = transfers.lockById(assessing.getId()).orElseThrow();
                if (current.getStatus() != Status.ASSESSING) {
                    return current;
                }
                return apply(current, decision);
            });
        } catch (InsufficientDuringRelease e) {
            // The money went to another transfer while the AI was thinking: nothing happened, so the
            // ASSESSING row is removed and the user may retry with the same key.
            transaction.executeWithoutResult(status -> transfers.lockById(assessing.getId())
                    .filter(row -> row.getStatus() == Status.ASSESSING).ifPresent(transfers::delete));
            throw insufficient();
        }
    }

    private static Decision fromAssessment(Assessment assessment) {
        String level = assessment.riskLevel().name();
        if (assessment.riskLevel() == RiskLevel.LOW && !assessment.interrupt()) {
            return Decision.released(level);
        }
        String question = assessment.firstQuestion().filter(q -> !q.isBlank()).orElse(null);
        return question == null
                ? Decision.held(level, HoldReason.AI_RISK, HoldMode.SCRIPTED, SCRIPTED_FIRST_QUESTION)
                : Decision.held(level, HoldReason.AI_RISK, HoldMode.AI, question);
    }

    /** Applies a decision inside the current transaction: state, money, ledger, events. */
    private TransferEntity apply(TransferEntity transfer, Decision decision) {
        TransferStateMachine.check(transfer.getStatus(), decision.status());
        Instant now = clock.instant();
        Instant expires = decision.status() == Status.HELD ? now.plus(config.holdTtl()) : null;
        transfer.decide(decision.status(), decision.riskLevel(), decision.reason(), decision.mode(), decision.question(),
                expires, now);
        TransferEntity saved = transfers.saveAndFlush(transfer);
        if (decision.status() == Status.HELD) interventions.open(saved);
        if (decision.status() == Status.RELEASED) {
            Wallets.Moved moved = wallets.move(saved.getUserId(), saved.getRecipientId(), saved.getAmountMinor())
                    .orElseThrow(InsufficientDuringRelease::new);
            ledger.save(new LedgerEntryEntity(saved.getId(), saved.getUserId(), LedgerEntryEntity.DEBIT,
                    saved.getAmountMinor(), moved.senderBalanceAfter(), now));
            ledger.save(new LedgerEntryEntity(saved.getId(), saved.getRecipientId(), LedgerEntryEntity.CREDIT,
                    saved.getAmountMinor(), moved.recipientBalanceAfter(), now));
        }
        events.decided(saved, now);
        return saved;
    }

    private Created replay(TransferEntity existing, String hash, UUID userId) {
        if (!existing.getRequestHash().equals(hash)) {
            throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used for a different transfer.");
        }
        long balance = wallets.balanceOf(userId).orElse(0L);
        return new Created(views.of(existing, userId).withBalance(balance), false);
    }

    /** Another request with the same key is running: wait briefly for its row, then answer like it. */
    private Created awaitDuplicate(UUID userId, UUID key, String hash) {
        Instant until = clock.instant().plus(DUPLICATE_WAIT);
        while (clock.instant().isBefore(until)) {
            Optional<TransferEntity> row = transfers.findByUserIdAndIdempotencyKey(userId, key);
            if (row.isPresent()) {
                return replay(row.get(), hash, userId);
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_IN_PROGRESS",
                "A request with this Idempotency-Key is still being processed. Retry shortly.", Duration.ofSeconds(1));
    }

    private AccountDirectory.Account resolveRecipient(UUID userId, String query) {
        AccountDirectory.Account account = switch (accounts.find(query)) {
            case AccountDirectory.Lookup.Found found -> found.account();
            case AccountDirectory.Lookup.NotFound notFound -> throw accountNotFound();
            case AccountDirectory.Lookup.Invalid invalid -> throw new ApiException(HttpStatus.BAD_REQUEST,
                    "LOOKUP_QUERY_INVALID", "Enter a username, a 10-digit account number or a Secure Shark QR code.");
        };
        if (account.id().equals(userId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "TRANSFER_TO_SELF", "You cannot send money to yourself.");
        }
        if (!wallets.canReceive(account.id())) {
            throw accountNotFound();
        }
        return account;
    }

    private static UUID parseKey(String raw) {
        try {
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException();
            }
            return UUID.fromString(raw.strip());
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_INVALID",
                    "Send a UUID in the Idempotency-Key header.");
        }
    }

    /** SHA-256 of what defines the transfer; the session id is excluded (it may differ on a retry). */
    private static String requestHash(CreateTransferRequest request, String note) {
        SignalsDto s = request.signals();
        String canonical = String.join("\n", request.recipient().strip().toLowerCase(Locale.ROOT),
                Long.toString(request.amountMinor()), note == null ? "" : note, Long.toString(s.msFromOpenToConfirm()),
                Boolean.toString(s.accountPasted()), Integer.toString(s.backgroundCount()),
                Integer.toString(s.confirmAttempts()))
                // P28a fields join the hash only when sent, so requests from older apps keep their hash.
                + (s.callActive() == null ? "" : "\ncall=" + s.callActive())
                + (s.screenCaptured() == null ? "" : "\nscreen=" + s.screenCaptured())
                + (request.pauseAnswer() == null ? "" : "\npause=" + request.pauseAnswer())
                // P29 fields, likewise only when sent.
                + (s.amountEdits() == null ? "" : "\nedits=" + s.amountEdits())
                + (s.confirmDwellMs() == null ? "" : "\ndwell=" + s.confirmDwellMs())
                + (s.backtracks() == null ? "" : "\nback=" + s.backtracks())
                + (s.screenSharedEarlier() == null ? "" : "\nshared=" + s.screenSharedEarlier())
                + (s.sensitiveInCall() == null ? "" : "\nsensitive=" + s.sensitiveInCall())
                + (request.precheckId() == null ? "" : "\nprecheck=" + request.precheckId());
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static ApiException accountNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "No account matches this recipient.");
    }

    private static ApiException insufficient() {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INSUFFICIENT_BALANCE",
                "Your balance is not enough for this transfer.");
    }

    private static ApiException unauthorized() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "A valid access token is required.");
    }
}
