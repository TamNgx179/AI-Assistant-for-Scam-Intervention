package com.scamintervention.platform.features.chat;

import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.auth.AccountDirectory;
import com.scamintervention.platform.features.chat.dto.ChatDtos.ConversationPage;
import com.scamintervention.platform.features.chat.dto.ChatDtos.ConversationResponse;
import com.scamintervention.platform.features.chat.dto.ChatDtos.LastMessage;
import com.scamintervention.platform.features.chat.dto.ChatDtos.MessagePage;
import com.scamintervention.platform.features.chat.dto.ChatDtos.MessageResponse;
import com.scamintervention.platform.features.chat.dto.ChatDtos.Peer;
import com.scamintervention.platform.features.chat.dto.ChatDtos.ScanSettings;
import com.scamintervention.platform.features.chat.dto.ChatDtos.SendRequest;
import com.scamintervention.platform.features.featureflag.Feature;
import com.scamintervention.platform.features.featureflag.FeatureFlags;
import com.scamintervention.platform.features.notification.NotificationPublisher;
import com.scamintervention.platform.features.notification.NotificationType;

/**
 * 1-1 chat between wallet users (P18). Membership is checked on every call: anything about a
 * conversation the caller is not in answers 404, as if it did not exist. Messages are numbered per
 * conversation under the conversation row lock; a retry with the same client message id returns the
 * first message. Push notices carry the conversation id only, never content.
 */
@Service
@Profile("api")
class ChatService {

    static final int MAX_TEXT = 1000;
    static final int PAGE = 30;
    static final int MAX_PAGE = 50;
    private static final Duration MINUTE = Duration.ofMinutes(1);
    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    /** What a send produced; {@code created} false for a replay of the same client message id. */
    record Sent(MessageResponse message, boolean created) {
    }

    /** The stored picture of an IMAGE message. */
    record StoredImage(byte[] jpeg) {
    }

    private record Conversation(UUID id, UUID low, UUID high, long lastSeq, long lowRead, long highRead) {

        UUID peerOf(UUID me) {
            return me.equals(low) ? high : low;
        }

        boolean isLow(UUID me) {
            return me.equals(low);
        }
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final AccountDirectory accounts;
    private final NotificationPublisher notifications;
    private final FeatureFlags features;
    private final RedisRateLimiter rateLimiter;
    private final ChatAnalysis analysis;
    private final AppProperties.Chat config;
    private final Clock clock = Clock.systemUTC();

    ChatService(NamedParameterJdbcTemplate jdbc, TransactionTemplate transaction, AccountDirectory accounts,
            NotificationPublisher notifications, FeatureFlags features, RedisRateLimiter rateLimiter, ChatAnalysis analysis,
            AppProperties properties) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.accounts = accounts;
        this.notifications = notifications;
        this.features = features;
        this.rateLimiter = rateLimiter;
        this.analysis = analysis;
        this.config = properties.chat();
    }

    // ---- conversations ----

    ConversationResponse start(UUID me, String recipientQuery) {
        features.require(Feature.CHAT);
        AccountDirectory.Account peer = switch (accounts.find(recipientQuery)) {
            case AccountDirectory.Lookup.Found found -> found.account();
            case AccountDirectory.Lookup.NotFound notFound -> throw new ApiException(HttpStatus.NOT_FOUND,
                    "ACCOUNT_NOT_FOUND", "No account matches this username or account number.");
            case AccountDirectory.Lookup.Invalid invalid -> throw new ApiException(HttpStatus.BAD_REQUEST,
                    "LOOKUP_QUERY_INVALID", "Enter a username or a 10-digit account number.");
        };
        if (peer.id().equals(me)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CHAT_SELF", "You cannot chat with yourself.");
        }
        // PostgreSQL orders uuid by unsigned bytes, which is the order of the lowercase hex text; Java's
        // UUID.compareTo is signed and would break ck_conversation_order for some pairs.
        UUID low = me.toString().compareTo(peer.id().toString()) < 0 ? me : peer.id();
        UUID high = low.equals(me) ? peer.id() : me;
        MapSqlParameterSource pair = new MapSqlParameterSource("low", low).addValue("high", high)
                .addValue("id", UUID.randomUUID()).addValue("now", Timestamp.from(clock.instant()));
        // Concurrent starts from both sides end on the same row.
        jdbc.update("""
                insert into conversation (id, user_low, user_high, created_at) values (:id, :low, :high, :now)
                on conflict (user_low, user_high) do nothing""", pair);
        UUID id = jdbc.queryForObject("select id from conversation where user_low = :low and user_high = :high", pair, UUID.class);
        return view(me, id);
    }

    ConversationPage list(UUID me, String cursor) {
        features.require(Feature.CHAT);
        MapSqlParameterSource params = new MapSqlParameterSource("me", me).addValue("limit", PAGE + 1);
        String after = "";
        if (cursor != null && !cursor.isBlank()) {
            try {
                String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", 2);
                params.addValue("beforeAt", Timestamp.from(Instant.parse(parts[0]))).addValue("beforeId", UUID.fromString(parts[1]));
                after = " and (coalesce(c.last_message_at, c.created_at), c.id) < (:beforeAt, :beforeId)";
            } catch (RuntimeException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "CURSOR_INVALID", "The cursor is not valid.");
            }
        }
        List<Row> rows = jdbc.query(LIST_SQL + after + " order by coalesce(c.last_message_at, c.created_at) desc, c.id desc limit :limit",
                params, (rs, i) -> row(rs));
        boolean more = rows.size() > PAGE;
        List<Row> page = more ? rows.subList(0, PAGE) : rows;
        String next = null;
        if (more) {
            Row last = page.get(page.size() - 1);
            next = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString((last.sortAt() + "|" + last.id()).getBytes(StandardCharsets.UTF_8));
        }
        return new ConversationPage(responses(me, page), next);
    }

    ConversationResponse view(UUID me, UUID conversationId) {
        List<Row> rows = jdbc.query(LIST_SQL + " and c.id = :id", new MapSqlParameterSource("me", me).addValue("id", conversationId),
                (rs, i) -> row(rs));
        if (rows.isEmpty()) {
            throw notFound();
        }
        return responses(me, rows).get(0);
    }

    private static final String LIST_SQL = """
            select c.id, case when c.user_low = :me then c.user_high else c.user_low end as peer_id,
                   c.last_seq, case when c.user_low = :me then c.low_read_seq else c.high_read_seq end as my_read,
                   case when c.user_low = :me then c.high_read_seq else c.low_read_seq end as peer_read,
                   coalesce(c.last_message_at, c.created_at) as sort_at,
                   m.seq as m_seq, m.kind as m_kind, m.body as m_body, m.sender_id as m_sender, m.created_at as m_at,
                   r.level as risk,
                   exists (select 1 from chat_block b where b.blocker_id = :me
                           and b.blocked_id = case when c.user_low = :me then c.user_high else c.user_low end) as blocked_by_me,
                   exists (select 1 from chat_block b where b.blocked_id = :me
                           and b.blocker_id = case when c.user_low = :me then c.user_high else c.user_low end) as blocked_me
            from conversation c
            left join chat_message m on m.conversation_id = c.id and m.seq = c.last_seq
            left join chat_risk r on r.conversation_id = c.id and r.protected_user_id = :me
            where (c.user_low = :me or c.user_high = :me)""";

    private record Row(UUID id, UUID peerId, long lastSeq, long myRead, long peerRead, Instant sortAt, Long mSeq, String mKind,
            String mBody, UUID mSender, Instant mAt, String risk, boolean blockedByMe, boolean blockedMe) {
    }

    private static Row row(ResultSet rs) throws SQLException {
        Timestamp at = rs.getTimestamp("m_at");
        long mSeq = rs.getLong("m_seq");
        return new Row(rs.getObject("id", UUID.class), rs.getObject("peer_id", UUID.class), rs.getLong("last_seq"),
                rs.getLong("my_read"), rs.getLong("peer_read"), rs.getTimestamp("sort_at").toInstant(),
                rs.wasNull() ? null : mSeq, rs.getString("m_kind"), rs.getString("m_body"), rs.getObject("m_sender", UUID.class),
                at == null ? null : at.toInstant(), rs.getString("risk"), rs.getBoolean("blocked_by_me"), rs.getBoolean("blocked_me"));
    }

    private List<ConversationResponse> responses(UUID me, List<Row> rows) {
        Set<UUID> peers = new HashSet<>();
        rows.forEach(r -> {
            if (r.peerId() != null) {
                peers.add(r.peerId());
            }
        });
        Map<UUID, AccountDirectory.Account> found = peers.isEmpty() ? Map.of() : accounts.findAll(peers);
        List<ConversationResponse> out = new ArrayList<>(rows.size());
        for (Row r : rows) {
            AccountDirectory.Account account = r.peerId() == null ? null : found.get(r.peerId());
            Peer peer = account == null ? new Peer(null, null, null, true)
                    : new Peer(account.accountNumber(), account.username(), account.avatarUrl(), false);
            LastMessage last = r.mSeq() == null ? null : new LastMessage(r.mSeq(), r.mKind(), preview(r.mKind(), r.mBody()),
                    me.equals(r.mSender()), r.mAt());
            boolean canSend = account != null && !r.blockedByMe() && !r.blockedMe();
            out.add(new ConversationResponse(r.id(), peer, last, Math.max(0, r.lastSeq() - r.myRead()), r.myRead(), r.peerRead(),
                    r.risk(), r.blockedByMe(), canSend, r.sortAt()));
        }
        return out;
    }

    private static String preview(String kind, String body) {
        if ("IMAGE".equals(kind)) {
            return "[Ảnh]";
        }
        String text = body == null ? "" : body.strip();
        return text.length() > 80 ? text.substring(0, 80) + "…" : text;
    }

    // ---- messages ----

    MessagePage messages(UUID me, UUID conversationId, Long before, Long after, Integer limit) {
        features.require(Feature.CHAT);
        Conversation c = member(me, conversationId);
        int size = limit == null ? PAGE : limit;
        if (size < 1 || size > MAX_PAGE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "LIMIT_OUT_OF_RANGE", "limit must be between 1 and 50.");
        }
        MapSqlParameterSource params = new MapSqlParameterSource("id", conversationId).addValue("limit", size + 1);
        List<MessageResponse> items;
        boolean older;
        if (after != null) {
            params.addValue("after", after);
            List<MessageResponse> rows = jdbc.query(MESSAGE_SQL + " and m.seq > :after order by m.seq asc limit :limit", params,
                    (rs, i) -> message(rs, me));
            items = rows.size() > size ? rows.subList(0, size) : rows;
            older = after > 0;
        } else {
            params.addValue("before", before == null ? Long.MAX_VALUE : before);
            List<MessageResponse> rows = new ArrayList<>(jdbc.query(
                    MESSAGE_SQL + " and m.seq < :before order by m.seq desc limit :limit", params, (rs, i) -> message(rs, me)));
            older = rows.size() > size;
            if (older) {
                rows = rows.subList(0, size);
            }
            Collections.reverse(rows);
            items = rows;
        }
        return new MessagePage(items, older, c.isLow(me) ? c.highRead() : c.lowRead());
    }

    private static final String MESSAGE_SQL = """
            select m.id, m.seq, m.kind, m.body, m.sender_id, m.client_message_id, m.created_at, i.width, i.height
            from chat_message m left join chat_image i on i.message_id = m.id
            where m.conversation_id = :id""";

    private static MessageResponse message(ResultSet rs, UUID me) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        String kind = rs.getString("kind");
        int width = rs.getInt("width");
        Integer w = rs.wasNull() ? null : width;
        int height = rs.getInt("height");
        Integer h = rs.wasNull() ? null : height;
        UUID sender = rs.getObject("sender_id", UUID.class);
        return new MessageResponse(id, rs.getLong("seq"), kind, rs.getString("body"),
                "IMAGE".equals(kind) ? "/v1/chat/images/" + id : null, w, h, me.equals(sender),
                me.equals(sender) ? rs.getObject("client_message_id", UUID.class) : null, rs.getTimestamp("created_at").toInstant());
    }

    Sent send(UUID me, UUID conversationId, SendRequest request) {
        features.require(Feature.CHAT);
        Conversation c = member(me, conversationId);
        Optional<MessageResponse> replay = existing(me, conversationId, request.clientMessageId());
        if (replay.isPresent()) {
            return new Sent(replay.get(), false);
        }
        UUID peer = c.peerOf(me);
        if (peer == null) {
            throw new ApiException(HttpStatus.CONFLICT, "CHAT_PEER_GONE", "This account no longer exists.");
        }
        if (blockedEitherWay(me, peer)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CHAT_BLOCKED", "Messages between you and this account are blocked.");
        }
        String kind = request.kind() == null ? "" : request.kind().strip().toUpperCase();
        String text = null;
        ChatImages.Image image = null;
        switch (kind) {
            case "TEXT" -> {
                text = request.text() == null ? "" : request.text().strip();
                if (text.isEmpty() || text.length() > MAX_TEXT) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "CHAT_TEXT_INVALID", "Write 1 to 1000 characters.");
                }
            }
            case "IMAGE" -> {
                byte[] raw;
                try {
                    raw = Base64.getMimeDecoder().decode(request.imageBase64() == null ? "" : request.imageBase64());
                } catch (IllegalArgumentException e) {
                    throw ChatImages.invalid();
                }
                limit("chat-image-user", me, config.imagesPerWindow(), config.imageWindow());
                image = ChatImages.normalize(raw);
            }
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "CHAT_KIND_INVALID", "kind must be TEXT or IMAGE.");
        }
        limit("chat-message-user", me, config.messagesPerMinute(), MINUTE);
        String body = text;
        ChatImages.Image picture = image;
        MessageResponse saved = transaction.execute(status -> {
            Long last = jdbc.queryForObject("select last_seq from conversation where id = :id for update",
                    new MapSqlParameterSource("id", conversationId), Long.class);
            // A concurrent retry may have committed while this one waited for the lock.
            Optional<MessageResponse> raced = existing(me, conversationId, request.clientMessageId());
            if (raced.isPresent()) {
                return raced.get();
            }
            long seq = (last == null ? 0 : last) + 1;
            UUID id = UUID.randomUUID();
            Instant now = clock.instant();
            jdbc.update("""
                    insert into chat_message (id, conversation_id, seq, sender_id, kind, body, client_message_id, created_at)
                    values (:id, :conversation, :seq, :sender, :kind, :body, :client, :now)""",
                    new MapSqlParameterSource("id", id).addValue("conversation", conversationId).addValue("seq", seq)
                            .addValue("sender", me).addValue("kind", kind).addValue("body", body)
                            .addValue("client", request.clientMessageId()).addValue("now", Timestamp.from(now)));
            if (picture != null) {
                jdbc.update("insert into chat_image (message_id, image, width, height) values (:id, :image, :w, :h)",
                        new MapSqlParameterSource("id", id).addValue("image", picture.jpeg()).addValue("w", picture.width())
                                .addValue("h", picture.height()));
            }
            // Sending reads everything before it, so the sender's own messages never count as unread.
            jdbc.update((c.isLow(me)
                    ? "update conversation set last_seq = :seq, last_message_at = :now, low_read_seq = :seq where id = :id"
                    : "update conversation set last_seq = :seq, last_message_at = :now, high_read_seq = :seq where id = :id"),
                    new MapSqlParameterSource("seq", seq).addValue("now", Timestamp.from(now)).addValue("id", conversationId));
            notifications.publish(peer, NotificationType.CHAT_MESSAGE, Map.of("conversationId", conversationId.toString()));
            return new MessageResponse(id, seq, kind, body, picture == null ? null : "/v1/chat/images/" + id,
                    picture == null ? null : picture.width(), picture == null ? null : picture.height(), true,
                    request.clientMessageId(), now);
        });
        if ("TEXT".equals(kind)) {
            analysis.requested(conversationId);
        }
        log.info("chat_sent conversation={} seq={} kind={}", conversationId, saved.seq(), kind);
        return new Sent(saved, true);
    }

    private Optional<MessageResponse> existing(UUID me, UUID conversationId, UUID clientMessageId) {
        List<MessageResponse> rows = jdbc.query(MESSAGE_SQL + " and m.sender_id = :me and m.client_message_id = :client",
                new MapSqlParameterSource("id", conversationId).addValue("me", me).addValue("client", clientMessageId),
                (rs, i) -> message(rs, me));
        return rows.stream().findFirst();
    }

    StoredImage image(UUID me, UUID messageId) {
        List<byte[]> rows = jdbc.query("""
                select i.image from chat_image i join chat_message m on m.id = i.message_id
                join conversation c on c.id = m.conversation_id
                where i.message_id = :id and (c.user_low = :me or c.user_high = :me)""",
                new MapSqlParameterSource("id", messageId).addValue("me", me), (rs, i) -> rs.getBytes(1));
        if (rows.isEmpty()) {
            throw notFound();
        }
        return new StoredImage(rows.get(0));
    }

    void read(UUID me, UUID conversationId, long seq) {
        Conversation c = member(me, conversationId);
        // Monotonic and never beyond the last message: a stale or forged mark changes nothing.
        String column = c.isLow(me) ? "low_read_seq" : "high_read_seq";
        jdbc.update("update conversation set " + column + " = greatest(" + column + ", least(:seq, last_seq)) where id = :id",
                new MapSqlParameterSource("seq", Math.max(0, seq)).addValue("id", conversationId));
    }

    // ---- block and report ----

    ConversationResponse block(UUID me, UUID conversationId, boolean blocked) {
        Conversation c = member(me, conversationId);
        UUID peer = c.peerOf(me);
        if (peer != null) {
            MapSqlParameterSource params = new MapSqlParameterSource("me", me).addValue("peer", peer)
                    .addValue("now", Timestamp.from(clock.instant()));
            jdbc.update(blocked
                    ? "insert into chat_block (blocker_id, blocked_id, created_at) values (:me, :peer, :now) on conflict do nothing"
                    : "delete from chat_block where blocker_id = :me and blocked_id = :peer", params);
            log.info("chat_block conversation={} blocked={}", conversationId, blocked);
        }
        return view(me, conversationId);
    }

    void report(UUID me, UUID conversationId, String reason, UUID messageId) {
        Conversation c = member(me, conversationId);
        if (messageId != null) {
            Integer inside = jdbc.queryForObject("select count(*) from chat_message where id = :m and conversation_id = :c",
                    new MapSqlParameterSource("m", messageId).addValue("c", conversationId), Integer.class);
            if (inside == null || inside == 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "CHAT_MESSAGE_INVALID", "This message is not in the conversation.");
            }
        }
        limit("chat-report-user", me, 10, Duration.ofHours(1));
        jdbc.update("""
                insert into chat_report (id, reporter_id, reported_id, conversation_id, message_id, reason, created_at)
                values (:id, :me, :peer, :c, :m, :reason, :now)""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("me", me).addValue("peer", c.peerOf(me))
                        .addValue("c", conversationId).addValue("m", messageId).addValue("reason", reason.strip())
                        .addValue("now", Timestamp.from(clock.instant())));
        log.info("chat_reported conversation={}", conversationId);
    }

    // ---- scan settings ----

    ScanSettings scanSettings(UUID me) {
        List<ScanSettings> rows = jdbc.query("select scan_enabled, notice_seen_at from chat_settings where user_id = :me",
                new MapSqlParameterSource("me", me), (rs, i) -> new ScanSettings(rs.getBoolean(1), rs.getTimestamp(2) != null));
        return rows.isEmpty() ? new ScanSettings(true, false) : rows.get(0);
    }

    ScanSettings setScan(UUID me, boolean enabled) {
        jdbc.update("""
                insert into chat_settings (user_id, scan_enabled, updated_at) values (:me, :on, :now)
                on conflict (user_id) do update set scan_enabled = excluded.scan_enabled, updated_at = excluded.updated_at""",
                new MapSqlParameterSource("me", me).addValue("on", enabled).addValue("now", Timestamp.from(clock.instant())));
        log.info("chat_scan_changed enabled={}", enabled);
        return scanSettings(me);
    }

    ScanSettings noticeSeen(UUID me) {
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.update("""
                insert into chat_settings (user_id, scan_enabled, notice_seen_at, updated_at) values (:me, true, :now, :now)
                on conflict (user_id) do update set notice_seen_at = coalesce(chat_settings.notice_seen_at, excluded.notice_seen_at),
                    updated_at = excluded.updated_at""",
                new MapSqlParameterSource("me", me).addValue("now", now));
        return scanSettings(me);
    }

    // ---- helpers ----

    private Conversation member(UUID me, UUID conversationId) {
        List<Conversation> rows = jdbc.query("""
                select id, user_low, user_high, last_seq, low_read_seq, high_read_seq from conversation
                where id = :id and (user_low = :me or user_high = :me)""",
                new MapSqlParameterSource("id", conversationId).addValue("me", me),
                (rs, i) -> new Conversation(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                        rs.getLong(4), rs.getLong(5), rs.getLong(6)));
        if (rows.isEmpty()) {
            throw notFound();
        }
        return rows.get(0);
    }

    private boolean blockedEitherWay(UUID me, UUID peer) {
        Integer n = jdbc.queryForObject("""
                select count(*) from chat_block where (blocker_id = :me and blocked_id = :peer)
                or (blocker_id = :peer and blocked_id = :me)""",
                new MapSqlParameterSource("me", me).addValue("peer", peer), Integer.class);
        return n != null && n > 0;
    }

    private void limit(String bucket, UUID me, int limit, Duration window) {
        rateLimiter.hit(bucket, me.toString(), limit, window).ifPresent(wait -> {
            log.info("rate_limited bucket={}", bucket);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Try again later.", wait);
        });
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "CONVERSATION_NOT_FOUND", "This conversation does not exist.");
    }
}
