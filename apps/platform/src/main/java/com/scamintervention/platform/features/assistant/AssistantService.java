package com.scamintervention.platform.features.assistant;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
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
import com.scamintervention.platform.features.assistant.dto.AssistantDtos.AskRequest;
import com.scamintervention.platform.features.assistant.dto.AssistantDtos.ExchangeResponse;
import com.scamintervention.platform.features.assistant.dto.AssistantDtos.HistoryPage;
import com.scamintervention.platform.features.assistant.dto.AssistantDtos.MessageResponse;
import com.scamintervention.platform.features.featureflag.Feature;
import com.scamintervention.platform.features.featureflag.FeatureFlags;

/**
 * The safety assistant (P19). Each user sees only their own messages. A question is stored, the AI is
 * asked with the masked question and a few masked earlier messages (nothing else about the user), and
 * the answer is stored; when the AI gives no usable answer the platform stores a topic answer of its
 * own, marked fallback. A retry with the same client message id returns the stored pair.
 */
@Service
@Profile("api")
class AssistantService {

    static final int MAX_TEXT = 1000;
    static final int PAGE = 30;
    static final int MAX_PAGE = 50;
    private static final Duration MINUTE = Duration.ofMinutes(1);
    private static final Duration DAY = Duration.ofDays(1);
    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);

    record Asked(ExchangeResponse exchange, boolean created) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final AiRiskPort ai;
    private final FeatureFlags features;
    private final RedisRateLimiter rateLimiter;
    private final AppProperties.Assistant config;
    private final Clock clock = Clock.systemUTC();

    AssistantService(NamedParameterJdbcTemplate jdbc, AiRiskPort ai, FeatureFlags features, RedisRateLimiter rateLimiter,
            AppProperties properties) {
        this.jdbc = jdbc;
        this.ai = ai;
        this.features = features;
        this.rateLimiter = rateLimiter;
        this.config = properties.assistant();
    }

    HistoryPage history(UUID me, Long before, Integer limit) {
        features.require(Feature.ASSISTANT);
        int size = limit == null ? PAGE : limit;
        if (size < 1 || size > MAX_PAGE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "LIMIT_OUT_OF_RANGE", "limit must be between 1 and 50.");
        }
        List<MessageResponse> rows = new ArrayList<>(jdbc.query(
                SELECT + " where user_id = :me and seq < :before order by seq desc limit :limit",
                new MapSqlParameterSource("me", me).addValue("before", before == null ? Long.MAX_VALUE : before)
                        .addValue("limit", size + 1), (rs, i) -> message(rs)));
        boolean older = rows.size() > size;
        if (older) {
            rows = new ArrayList<>(rows.subList(0, size));
        }
        Collections.reverse(rows);
        return new HistoryPage(rows, older);
    }

    Asked ask(UUID me, AskRequest request) {
        features.require(Feature.ASSISTANT);
        String text = request.text() == null ? "" : request.text().strip();
        if (text.isEmpty() || text.length() > MAX_TEXT) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ASSISTANT_TEXT_INVALID", "Write 1 to 1000 characters.");
        }
        Optional<ExchangeResponse> replay = stored(me, request.clientMessageId());
        if (replay.isPresent()) {
            return new Asked(replay.get(), false);
        }
        // Limits come after the replay check (a retry costs nothing) and before anything is stored or sent.
        limit("assistant-minute-user", me, config.messagesPerMinute(), MINUTE);
        limit("assistant-day-user", me, config.messagesPerDay(), DAY);

        List<AssistantTurn> history = recentTurns(me);
        UUID questionId = UUID.randomUUID();
        int inserted = jdbc.update("""
                insert into assistant_message (id, user_id, role, body, client_message_id, created_at)
                values (:id, :me, 'USER', :body, :client, :now)
                on conflict (user_id, client_message_id) where client_message_id is not null do nothing""",
                new MapSqlParameterSource("id", questionId).addValue("me", me).addValue("body", text)
                        .addValue("client", request.clientMessageId()).addValue("now", Timestamp.from(clock.instant())));
        if (inserted == 0) {
            // A concurrent request with the same id got there first.
            return stored(me, request.clientMessageId()).map(exchange -> new Asked(exchange, false))
                    .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "ASSISTANT_PENDING",
                            "This question is still being answered. Try again in a moment."));
        }

        AiResult<AssistantReply> result = ai.assistantChat(new AssistantQuery(userRef(me), TextMasking.mask(text), history));
        String answer;
        List<String> suggestions;
        boolean fallback;
        if (result instanceof AiResult.Ok<AssistantReply> ok) {
            answer = ok.value().answer();
            suggestions = ok.value().suggestions();
            fallback = false;
        } else {
            AssistantFallback.Answer written = AssistantFallback.answer(text);
            answer = written.text();
            suggestions = written.suggestions();
            fallback = true;
            log.info("assistant_fallback reason={} topic={}", ((AiResult.Fallback<AssistantReply>) result).reason(), written.topic());
        }
        jdbc.update("""
                insert into assistant_message (id, user_id, role, body, fallback, suggestions, reply_to, created_at)
                values (:id, :me, 'ASSISTANT', :body, :fallback, :suggestions, :question, :now)""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("me", me).addValue("body", answer)
                        .addValue("fallback", fallback)
                        .addValue("suggestions", suggestions.isEmpty() ? null : String.join("\n", suggestions))
                        .addValue("question", questionId).addValue("now", Timestamp.from(clock.instant())));
        log.info("assistant_answered fallback={}", fallback);
        return new Asked(stored(me, request.clientMessageId()).orElseThrow(), true);
    }

    void clear(UUID me) {
        // Allowed while the flag is off: people can always remove their own history.
        int removed = jdbc.update("delete from assistant_message where user_id = :me", new MapSqlParameterSource("me", me));
        log.info("assistant_cleared messages={}", removed);
    }

    // ---- helpers ----

    private static final String SELECT =
            "select id, seq, role, body, fallback, suggestions, client_message_id, created_at from assistant_message";

    private Optional<ExchangeResponse> stored(UUID me, UUID clientMessageId) {
        List<MessageResponse> question = jdbc.query(SELECT + " where user_id = :me and client_message_id = :client",
                new MapSqlParameterSource("me", me).addValue("client", clientMessageId), (rs, i) -> message(rs));
        if (question.isEmpty()) {
            return Optional.empty();
        }
        List<MessageResponse> answer = jdbc.query(SELECT + " where user_id = :me and reply_to = :question",
                new MapSqlParameterSource("me", me).addValue("question", question.get(0).id()), (rs, i) -> message(rs));
        return answer.isEmpty() ? Optional.empty() : Optional.of(new ExchangeResponse(question.get(0), answer.get(0)));
    }

    /** The user's latest messages, oldest first and masked; answers are masked too in case they quote the user. */
    private List<AssistantTurn> recentTurns(UUID me) {
        if (config.historyTurns() == 0) {
            return List.of();
        }
        List<AssistantTurn> turns = new ArrayList<>(jdbc.query(
                "select role, body from assistant_message where user_id = :me order by seq desc limit :n",
                new MapSqlParameterSource("me", me).addValue("n", config.historyTurns()),
                (rs, i) -> new AssistantTurn("USER".equals(rs.getString(1)), TextMasking.mask(rs.getString(2)))));
        Collections.reverse(turns);
        return turns;
    }

    private static MessageResponse message(ResultSet rs) throws SQLException {
        String suggestions = rs.getString("suggestions");
        return new MessageResponse(rs.getObject("id", UUID.class), rs.getLong("seq"), rs.getString("role"), rs.getString("body"),
                rs.getBoolean("fallback"), suggestions == null ? List.of() : Arrays.asList(suggestions.split("\n")),
                rs.getObject("client_message_id", UUID.class), rs.getTimestamp("created_at").toInstant());
    }

    /** Opaque and stable per user, so the AI team can follow a conversation without knowing who it is. */
    static String userRef(UUID me) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(("assistant:" + me).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void limit(String bucket, UUID me, int limit, Duration window) {
        rateLimiter.hit(bucket, me.toString(), limit, window).ifPresent(wait -> {
            log.info("rate_limited bucket={}", bucket);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many questions. Try again later.", wait);
        });
    }
}
