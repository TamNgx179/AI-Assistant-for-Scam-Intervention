package com.scamintervention.platform.features.chat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.ai.AiResult;
import com.scamintervention.platform.features.ai.AiRiskPort;
import com.scamintervention.platform.features.ai.ChatLine;
import com.scamintervention.platform.features.ai.ConversationQuery;
import com.scamintervention.platform.features.ai.ConversationRisk;
import com.scamintervention.platform.features.featureflag.Feature;
import com.scamintervention.platform.features.featureflag.FeatureFlags;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;

/**
 * Background analysis of recent chat text (P18). A new TEXT message asks for an analysis; Redis
 * keeps at most one pending per conversation, run {@code analysisDebounce} later so a burst of
 * messages is read once, and at most {@code analysesPerDay} per conversation. Nothing is sent unless
 * the CHAT_SCAN flag is on and BOTH members have scanning on and have seen the notice. Each member
 * gets their own call (SELF = their lines). Failures store nothing and never affect sending.
 */
@Service
@Profile("api")
class ChatAnalysis {

    private static final Logger log = LoggerFactory.getLogger(ChatAnalysis.class);

    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    private final AiRiskPort ai;
    private final FeatureFlags features;
    private final AppProperties.Chat config;
    private final MeterRegistry meters;
    private final ScheduledThreadPoolExecutor executor;
    private final Clock clock = Clock.systemUTC();

    ChatAnalysis(JdbcTemplate jdbc, StringRedisTemplate redis, AiRiskPort ai, FeatureFlags features, AppProperties properties,
            MeterRegistry meters) {
        this.jdbc = jdbc;
        this.redis = redis;
        this.ai = ai;
        this.features = features;
        this.config = properties.chat();
        this.meters = meters;
        AtomicInteger n = new AtomicInteger();
        this.executor = new ScheduledThreadPoolExecutor(config.executorThreads(), r -> {
            Thread t = new Thread(r, "chat-analysis-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        this.executor.setRemoveOnCancelPolicy(true);
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }

    /** Called after a TEXT message is committed. Never throws. */
    void requested(UUID conversationId) {
        try {
            if (!features.isEnabled(Feature.CHAT_SCAN) || !bothConsent(conversationId)) {
                return;
            }
            if (executor.getQueue().size() >= config.executorQueue()) {
                count("dropped");
                return;
            }
            Boolean first = redis.opsForValue().setIfAbsent("chat:analysis:pending:" + conversationId, "1",
                    config.analysisDebounce().plusSeconds(5));
            if (!Boolean.TRUE.equals(first)) {
                return; // one already scheduled; it will read this message too
            }
            executor.schedule(() -> run(conversationId), config.analysisDebounce().toMillis(), TimeUnit.MILLISECONDS);
        } catch (RuntimeException e) {
            log.warn("chat_analysis_request_failed error={}", e.getClass().getSimpleName());
        }
    }

    private void run(UUID conversationId) {
        try {
            redis.delete("chat:analysis:pending:" + conversationId);
            if (!features.isEnabled(Feature.CHAT_SCAN) || !bothConsent(conversationId)) {
                return; // someone switched off while the job waited
            }
            String day = "chat:analysis:day:" + conversationId + ":" + LocalDate.now(clock.withZone(ZoneOffset.UTC));
            Long used = redis.opsForValue().increment(day);
            if (used != null && used == 1) {
                redis.expire(day, Duration.ofDays(1).plusHours(1));
            }
            if (used == null || used > config.analysesPerDay()) {
                count("capped");
                return;
            }
            Members members = members(conversationId);
            if (members == null) {
                return;
            }
            List<Row> rows = recentText(conversationId);
            if (rows.isEmpty()) {
                return;
            }
            long lastSeq = rows.get(rows.size() - 1).seq();
            analyzeFor(conversationId, members.low(), rows, lastSeq);
            analyzeFor(conversationId, members.high(), rows, lastSeq);
        } catch (RuntimeException e) {
            log.warn("chat_analysis_failed error={}", e.getClass().getSimpleName());
        }
    }

    private void analyzeFor(UUID conversationId, UUID member, List<Row> rows, long lastSeq) {
        Instant first = rows.get(0).createdAt();
        List<ChatLine> lines = new ArrayList<>(rows.size());
        for (Row row : rows) {
            lines.add(new ChatLine(member.equals(row.sender()), ChatMasking.mask(row.body()),
                    Math.max(0, Duration.between(first, row.createdAt()).toMillis())));
        }
        AiResult<ConversationRisk> result = ai.analyzeConversation(new ConversationQuery(ref(conversationId, member), lines));
        if (result instanceof AiResult.Ok<ConversationRisk> ok) {
            // Only a newer analysis may replace a stored one (two jobs can finish out of order).
            jdbc.update("""
                    insert into chat_risk (conversation_id, protected_user_id, level, analyzed_seq, analyzed_at)
                    values (?, ?, ?, ?, ?)
                    on conflict (conversation_id, protected_user_id) do update
                    set level = excluded.level, analyzed_seq = excluded.analyzed_seq, analyzed_at = excluded.analyzed_at
                    where chat_risk.analyzed_seq <= excluded.analyzed_seq""",
                    conversationId, member, ok.value().riskLevel().name(), lastSeq, java.sql.Timestamp.from(clock.instant()));
            count("ok");
            log.info("chat_analyzed conversation={} level={} seq={}", conversationId, ok.value().riskLevel(), lastSeq);
        } else {
            count("fallback");
        }
    }

    /** Both members exist, have scanning on and have seen the notice. */
    private boolean bothConsent(UUID conversationId) {
        Integer ready = jdbc.queryForObject("""
                select count(*) from conversation c
                join chat_settings s on s.user_id in (c.user_low, c.user_high)
                where c.id = ? and c.user_low is not null and c.user_high is not null
                  and s.scan_enabled and s.notice_seen_at is not null""", Integer.class, conversationId);
        return ready != null && ready == 2;
    }

    private record Members(UUID low, UUID high) {
    }

    private Members members(UUID conversationId) {
        return jdbc.query("select user_low, user_high from conversation where id = ?",
                rs -> rs.next() && rs.getObject(1) != null && rs.getObject(2) != null
                        ? new Members(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)) : null,
                conversationId);
    }

    private record Row(long seq, UUID sender, String body, Instant createdAt) {
    }

    private List<Row> recentText(UUID conversationId) {
        List<Row> rows = jdbc.query("""
                select seq, sender_id, body, created_at from chat_message
                where conversation_id = ? and kind = 'TEXT' order by seq desc limit ?""",
                (rs, i) -> new Row(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getTimestamp(4).toInstant()),
                conversationId, config.analysisLines());
        List<Row> oldestFirst = new ArrayList<>(rows);
        java.util.Collections.reverse(oldestFirst);
        return oldestFirst;
    }

    /** Opaque, stable per conversation and member; reveals neither id. */
    private static String ref(UUID conversationId, UUID member) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((conversationId + ":" + member).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void count(String outcome) {
        Counter.builder("chat_analysis_total").tag("outcome", outcome).register(meters).increment();
    }
}
