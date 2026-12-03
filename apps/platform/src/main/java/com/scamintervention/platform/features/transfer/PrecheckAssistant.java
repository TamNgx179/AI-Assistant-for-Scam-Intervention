package com.scamintervention.platform.features.transfer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.common.text.TextMasking;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.ai.AiResult;
import com.scamintervention.platform.features.ai.AiRiskPort;
import com.scamintervention.platform.features.ai.AssistantQuery;
import com.scamintervention.platform.features.ai.AssistantReply;
import com.scamintervention.platform.features.ai.AssistantTurn;
import com.scamintervention.platform.features.transfer.Prechecks.Turn;
import com.scamintervention.platform.features.transfer.Prechecks.Verdict;
import com.scamintervention.platform.features.transfer.dto.PrecheckDtos.CheckQuestion;
import com.scamintervention.platform.features.transfer.dto.PrecheckDtos.PrecheckChatResponse;

/**
 * The check of a WARN / HIGH precheck (P29 addendum, docs/spec.md rules 77-79): the ASSISTANT asks.
 * Questions come from ai-service's fixed bank, one at a time, {@link #QUESTIONS} in all, never twice;
 * the user answers YES / NO / UNSURE with a button or in their own words (read by the AI, UNSURE when
 * unclear). The verdict is computed and stored here, from each question's red-flag answer: RED_FLAG
 * when one answer is a red flag, else UNSURE when one answer is UNSURE, else OK. The AI never decides
 * it. When ai-service cannot be reached the platform asks its own copies of the general questions, so
 * the check always ends. Only the caller's own, open precheck can be used.
 */
@Service
@Profile("api")
class PrecheckAssistant {

    static final int QUESTIONS = 3;
    static final int HISTORY_TURNS = 10;
    static final String GREETING =
            "Mình là trợ lý an toàn của Secure Shark. Chưa có tiền nào được chuyển. Mình hỏi nhanh vài câu để chắc bạn an toàn nhé.";
    /** Asked when ai-service cannot be reached: the same texts as its bank, a "yes" is a red flag. */
    static final List<Turn> FALLBACK_QUESTIONS = List.of(
            new Turn("FALLBACK", "Khoản chuyển này có phải do người khác yêu cầu qua điện thoại hay tin nhắn không?", "YES", null, null, ""),
            new Turn("CALL_SECRET", "Họ có bảo bạn giữ bí mật, không được cúp máy hoặc phải chuyển ngay không?", "YES", null, null, ""),
            new Turn("CALL_AUTHORITY", "Họ có tự nhận là công an, ngân hàng, cơ quan nhà nước hay nhân viên hỗ trợ không?", "YES",
                    null, null, ""));
    private static final Set<String> LABELS = Set.of("YES", "NO", "UNSURE");
    private static final Duration HOUR = Duration.ofHours(1);
    private static final Logger log = LoggerFactory.getLogger(PrecheckAssistant.class);

    private final Prechecks prechecks;
    private final AiRiskPort ai;
    private final RedisRateLimiter rateLimiter;
    private final AppProperties.RiskScore config;
    private final Clock clock = Clock.systemUTC();

    PrecheckAssistant(Prechecks prechecks, AiRiskPort ai, RedisRateLimiter rateLimiter, AppProperties properties) {
        this.prechecks = prechecks;
        this.ai = ai;
        this.rateLimiter = rateLimiter;
        this.config = properties.riskScore();
    }

    /** No {@code choice} and no {@code message}: open (greeting and question 1, or the pending question). */
    PrecheckChatResponse ask(UUID me, UUID precheckId, String message, String choice) {
        Instant now = clock.instant();
        Prechecks.Stored precheck = prechecks.find(precheckId, me).filter(p -> p.open(now)).orElseThrow(PrecheckAssistant::notFound);
        if (precheck.verdict() != null) {
            return new PrecheckChatResponse("", null, precheck.verdict().name(), precheck.exchanges(), "PRESET", false);
        }
        List<Turn> turns = new ArrayList<>(precheck.turns());
        Turn pending = turns.isEmpty() || turns.get(turns.size() - 1).a() != null ? null : turns.get(turns.size() - 1);
        String text = message == null ? "" : message.strip();
        String button = choice != null && LABELS.contains(choice) ? choice : null;
        boolean answering = button != null || !text.isEmpty();
        if (pending != null && !answering) {
            return new PrecheckChatResponse("", question(pending, turns.size()), null, precheck.exchanges(), "PRESET", false);
        }
        if (pending == null) {
            return open(me, precheck, turns, now);
        }
        rateLimiter.hit("precheck-chat-user", me.toString(), config.chatPerHour(), HOUR).ifPresent(wait -> {
            log.info("rate_limited bucket=precheck-chat-user");
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many answers. Try again later.", wait);
        });
        String masked = TextMasking.mask(text);
        AiResult<AssistantReply> result = ai.assistantChat(query(me, precheck, button == null ? masked : "", false, button, turns));
        int answered = precheck.exchanges() + 1;
        String label;
        String bridge = "";
        String source;
        Turn next = null;
        if (result instanceof AiResult.Ok<AssistantReply> ok) {
            AssistantReply reply = ok.value();
            label = button != null ? button : LABELS.contains(reply.classified()) ? reply.classified() : "UNSURE";
            bridge = reply.answer();
            source = reply.source().isEmpty() ? "PRESET" : reply.source();
            if (!reply.question().isEmpty() && !askedIds(turns).contains(reply.questionId())) {
                next = new Turn(reply.questionId(), reply.question(), reply.questionRedFlag(), null, null, "");
            } else if (answered < QUESTIONS) {
                next = fallbackNext(turns);
            }
        } else {
            label = button != null ? button : "UNSURE";
            source = "PLATFORM";
            next = answered < QUESTIONS ? fallbackNext(turns) : null;
            log.info("precheck_check_fallback reason={}", ((AiResult.Fallback<AssistantReply>) result).reason());
        }
        turns.set(turns.size() - 1, pending.answered(label, button == null ? masked : null).withBridge(bridge));
        if (answered >= QUESTIONS) {
            next = null;
        }
        Verdict verdict = next == null ? verdictOf(turns) : null;
        if (next != null) {
            turns.add(next);
        }
        save(me, precheck, turns, answered, verdict, now);
        log.info("precheck_check answered={} source={} verdict={}", answered, source, verdict);
        return new PrecheckChatResponse(bridge, next == null ? null : question(next, turns.size()),
                verdict == null ? null : verdict.name(), answered, source, isFallback(source));
    }

    /** Greeting and question 1. */
    private PrecheckChatResponse open(UUID me, Prechecks.Stored precheck, List<Turn> turns, Instant now) {
        AiResult<AssistantReply> result = ai.assistantChat(query(me, precheck, "", true, null, turns));
        String greeting;
        String source;
        Turn first;
        if (result instanceof AiResult.Ok<AssistantReply> ok && !ok.value().question().isEmpty()) {
            AssistantReply reply = ok.value();
            greeting = reply.answer().isEmpty() ? GREETING : reply.answer();
            source = reply.source().isEmpty() ? "PRESET" : reply.source();
            first = new Turn(reply.questionId(), reply.question(), reply.questionRedFlag(), null, null, "");
        } else {
            greeting = GREETING;
            source = "PLATFORM";
            first = fallbackNext(turns);
        }
        turns.add(first);
        save(me, precheck, turns, precheck.exchanges(), null, now);
        log.info("precheck_check opening=true source={}", source);
        return new PrecheckChatResponse(greeting, question(first, turns.size()), null, precheck.exchanges(), source, isFallback(source));
    }

    private void save(UUID me, Prechecks.Stored precheck, List<Turn> turns, int answered, Verdict verdict, Instant now) {
        if (!prechecks.saveCheck(precheck.id(), me, turns, answered, verdict, precheck.exchanges(), precheck.turns().size(), now)) {
            // Used, expired or answered by a parallel request meanwhile: the app reopens the check.
            throw new ApiException(HttpStatus.CONFLICT, "PRECHECK_CHANGED", "This check changed. Open it again.");
        }
    }

    /** RED_FLAG when one answer is its question's red flag, else UNSURE when one answer is UNSURE, else OK. */
    static Verdict verdictOf(List<Turn> turns) {
        boolean unsure = false;
        for (Turn turn : turns) {
            if (turn.a() == null) {
                continue;
            }
            if (turn.a().equals(turn.flag())) {
                return Verdict.RED_FLAG;
            }
            unsure |= turn.a().equals("UNSURE");
        }
        return unsure ? Verdict.UNSURE : Verdict.OK;
    }

    private static Turn fallbackNext(List<Turn> turns) {
        Set<String> asked = askedIds(turns);
        return FALLBACK_QUESTIONS.stream().filter(q -> !asked.contains(q.id())).findFirst().orElse(FALLBACK_QUESTIONS.get(0));
    }

    private static Set<String> askedIds(List<Turn> turns) {
        Set<String> ids = new LinkedHashSet<>();
        turns.forEach(turn -> ids.add(turn.id()));
        return ids;
    }

    private static CheckQuestion question(Turn turn, int number) {
        return new CheckQuestion(turn.id(), turn.q(), number, QUESTIONS);
    }

    private static boolean isFallback(String source) {
        return "FALLBACK".equals(source) || "PLATFORM".equals(source);
    }

    /** Codes (top reasons first, then the other signals), the asked ids and at most ten masked turns. */
    private AssistantQuery query(UUID me, Prechecks.Stored precheck, String message, boolean opening, String choice, List<Turn> turns) {
        Set<String> codes = new LinkedHashSet<>(precheck.topReasons());
        codes.addAll(precheck.signals());
        List<AssistantTurn> history = new ArrayList<>();
        for (Turn turn : turns) {
            history.add(new AssistantTurn(false, turn.q()));
            if (turn.a() != null) {
                history.add(new AssistantTurn(true, turn.t() != null ? turn.t() : turn.a()));
            }
            if (turn.b() != null && !turn.b().isEmpty()) {
                history.add(new AssistantTurn(false, TextMasking.mask(turn.b())));
            }
        }
        return new AssistantQuery(userRef(me), message, history.subList(Math.max(0, history.size() - HISTORY_TURNS), history.size()),
                List.copyOf(codes), precheck.id().toString(), opening, true, List.copyOf(askedIds(turns)), choice);
    }

    /** The same opaque reference as the general assistant (P19), so the AI team can follow one user. */
    static String userRef(UUID me) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(("assistant:" + me).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "PRECHECK_NOT_FOUND", "This check has ended. Start the transfer again.");
    }
}
