package com.scamintervention.platform.features.session;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.ai.BehaviourEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * A session's state in Redis (docs/architecture.md "Luồng 0"). Everything that must not race is
 * one Lua script, so two batches with the same {@code seq} sent in parallel store one, and a
 * late score never overwrites a newer one:
 *
 * <ul>
 *   <li>{@code sess:{id}} hash: {@code owner}, {@code openedAt}, {@code lastSeq}, {@code strongSeq}, {@code scores}</li>
 *   <li>{@code sess:{id}:events} list: the last events as JSON</li>
 *   <li>{@code risk:{id}} string: the newest {@link Snapshot} as JSON</li>
 *   <li>{@code score-lock:{id}}: debounce marker</li>
 * </ul>
 *
 * Every key has the session TTL, renewed by each accepted batch. Methods throw Spring's Redis
 * exceptions when Redis is unusable; callers decide how to degrade.
 */
@Component
@Profile("api")
class SessionStore {

    enum IngestStatus { ACCEPTED, DUPLICATE, NOT_FOUND }

    /** Result of storing a batch. {@code riskJson} is the snapshot that existed at that moment, or empty. */
    record Ingested(IngestStatus status, String riskJson) {
    }

    /** How a request to start a scoring job ended. */
    enum Claim { CLAIMED, NO_SESSION, CAPPED, DEBOUNCED }

    /** The score of one session at one moment. {@code seq} is the last batch the AI saw. */
    record Snapshot(String level, List<String> signals, boolean interrupt, String question, long scoredAt, long seq) {
    }

    /** What the lane choice needs from a session. {@code snapshot} is null until something was scored. */
    record Stored(String owner, long strongSeq, Snapshot snapshot) {
    }

    /** The events a scoring job sends to the AI and the last batch they cover. */
    record Scorable(long lastSeq, List<BehaviourEvent> events) {
    }

    private record StoredEvent(String type, long atMs, java.util.Map<String, Long> values) {
    }

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> OPEN = RedisScript.of("""
            redis.call('HSET', KEYS[1], 'owner', ARGV[1], 'openedAt', ARGV[2], 'lastSeq', '0', 'strongSeq', '0', 'scores', '0')
            redis.call('PEXPIRE', KEYS[1], ARGV[3])
            return {'OK'}
            """, List.class);

    /** ARGV: owner, seq, ttlMs, keepEvents, strong(1/0), n, event1..eventN. */
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> INGEST = RedisScript.of("""
            local owner = redis.call('HGET', KEYS[1], 'owner')
            if (not owner) or owner ~= ARGV[1] then return {'NOT_FOUND', ''} end
            local last = tonumber(redis.call('HGET', KEYS[1], 'lastSeq')) or 0
            local seq = tonumber(ARGV[2])
            local risk = redis.call('GET', KEYS[3]) or ''
            if seq <= last then return {'DUPLICATE', risk} end
            redis.call('HSET', KEYS[1], 'lastSeq', ARGV[2])
            local n = tonumber(ARGV[6])
            if n > 0 then
              redis.call('RPUSH', KEYS[2], unpack(ARGV, 7, 6 + n))
              redis.call('LTRIM', KEYS[2], -tonumber(ARGV[4]), -1)
              if ARGV[5] == '1' then redis.call('HSET', KEYS[1], 'strongSeq', ARGV[2]) end
            end
            redis.call('PEXPIRE', KEYS[1], ARGV[3])
            redis.call('PEXPIRE', KEYS[2], ARGV[3])
            redis.call('PEXPIRE', KEYS[3], ARGV[3])
            return {'ACCEPTED', risk}
            """, List.class);

    /** KEYS: sess, score-lock. ARGV: maxScores, debounceMs. Returns CLAIMED / NO_SESSION / CAPPED / DEBOUNCED. */
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> CLAIM = RedisScript.of("""
            if not redis.call('HGET', KEYS[1], 'owner') then return {'NO_SESSION'} end
            if (tonumber(redis.call('HGET', KEYS[1], 'scores')) or 0) >= tonumber(ARGV[1]) then return {'CAPPED'} end
            if not redis.call('SET', KEYS[2], '1', 'NX', 'PX', ARGV[2]) then return {'DEBOUNCED'} end
            redis.call('HINCRBY', KEYS[1], 'scores', 1)
            return {'CLAIMED'}
            """, List.class);

    /** Gives back a slot taken by CLAIM whose job could not run (executor full). */
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> RELEASE = RedisScript.of("""
            redis.call('DEL', KEYS[2])
            if redis.call('HGET', KEYS[1], 'owner') then redis.call('HINCRBY', KEYS[1], 'scores', -1) end
            return {'OK'}
            """, List.class);

    /** Reads lastSeq and the kept events in one step, so the score is labelled with what it really covers. */
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> READ_FOR_SCORING = RedisScript.of("""
            if not redis.call('HGET', KEYS[1], 'owner') then return {} end
            local out = {redis.call('HGET', KEYS[1], 'lastSeq') or '0'}
            for _, e in ipairs(redis.call('LRANGE', KEYS[2], 0, -1)) do out[#out + 1] = e end
            return out
            """, List.class);

    /** KEYS: risk, sess. ARGV: snapshotJson, seq, ttlMs. 1 = written, 0 = a newer-or-equal score exists, -1 = no session. */
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> WRITE_SNAPSHOT = RedisScript.of("""
            if redis.call('EXISTS', KEYS[2]) == 0 then return {'GONE'} end
            local cur = redis.call('GET', KEYS[1])
            if cur then
              local ok, decoded = pcall(cjson.decode, cur)
              if ok and type(decoded) == 'table' and tonumber(decoded.seq) and tonumber(decoded.seq) >= tonumber(ARGV[2]) then
                return {'STALE'}
              end
            end
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[3])
            return {'WRITTEN'}
            """, List.class);

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> LOOKUP = RedisScript.of("""
            local owner = redis.call('HGET', KEYS[1], 'owner')
            if not owner then return {} end
            return {owner, redis.call('HGET', KEYS[1], 'strongSeq') or '0', redis.call('GET', KEYS[2]) or ''}
            """, List.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final AppProperties.Session config;

    SessionStore(StringRedisTemplate redis, JsonMapper json, AppProperties properties) {
        this.redis = redis;
        this.json = json;
        this.config = properties.session();
    }

    static String sessKey(UUID id) {
        return "sess:" + id;
    }

    static String eventsKey(UUID id) {
        return "sess:" + id + ":events";
    }

    static String riskKey(UUID id) {
        return "risk:" + id;
    }

    static String lockKey(UUID id) {
        return "score-lock:" + id;
    }

    void open(UUID sessionId, UUID userId, Instant now) {
        run(OPEN, List.of(sessKey(sessionId)), userId.toString(), Long.toString(now.toEpochMilli()), ttlMs());
    }

    /** Stores a batch (already filtered to allowed types) if {@code userId} owns the session and {@code seq} is new. */
    Ingested ingest(UUID sessionId, UUID userId, long seq, List<String> eventJson, boolean strong) {
        List<String> args = new ArrayList<>(List.of(userId.toString(), Long.toString(seq), ttlMs(),
                Integer.toString(config.keptEvents()), strong ? "1" : "0", Integer.toString(eventJson.size())));
        args.addAll(eventJson);
        List<?> out = run(INGEST, List.of(sessKey(sessionId), eventsKey(sessionId), riskKey(sessionId)), args.toArray());
        return new Ingested(IngestStatus.valueOf(String.valueOf(out.get(0))), out.size() > 1 ? String.valueOf(out.get(1)) : "");
    }

    /** Takes the right to run one scoring job: the session has not used its 20, and 3 s passed since the last one. */
    Claim claimScore(UUID sessionId) {
        List<?> out = run(CLAIM, List.of(sessKey(sessionId), lockKey(sessionId)),
                Integer.toString(config.maxScoresPerSession()), Long.toString(config.scoreDebounce().toMillis()));
        return Claim.valueOf(String.valueOf(out.get(0)));
    }

    void releaseScore(UUID sessionId) {
        run(RELEASE, List.of(sessKey(sessionId), lockKey(sessionId)));
    }

    Optional<Scorable> readForScoring(UUID sessionId) {
        List<?> out = run(READ_FOR_SCORING, List.of(sessKey(sessionId), eventsKey(sessionId)));
        if (out == null || out.isEmpty()) {
            return Optional.empty();
        }
        List<BehaviourEvent> events = new ArrayList<>();
        for (int i = 1; i < out.size(); i++) {
            StoredEvent stored = json.readValue(String.valueOf(out.get(i)), StoredEvent.class);
            events.add(new BehaviourEvent(stored.type(), stored.atMs(), stored.values()));
        }
        return Optional.of(new Scorable(Long.parseLong(String.valueOf(out.get(0))), events));
    }

    /** Writes {@code snapshot} unless a score covering the same or a later batch is already there. */
    boolean writeSnapshot(UUID sessionId, Snapshot snapshot) {
        List<?> out = run(WRITE_SNAPSHOT, List.of(riskKey(sessionId), sessKey(sessionId)), json.writeValueAsString(snapshot),
                Long.toString(snapshot.seq()), ttlMs());
        return "WRITTEN".equals(String.valueOf(out.get(0)));
    }

    /** Empty when the session does not exist (never opened, expired, or Redis lost it). */
    Optional<Stored> lookup(UUID sessionId) {
        List<?> out = run(LOOKUP, List.of(sessKey(sessionId), riskKey(sessionId)));
        if (out == null || out.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Stored(String.valueOf(out.get(0)), Long.parseLong(String.valueOf(out.get(1))),
                parseSnapshot(out.size() > 2 ? String.valueOf(out.get(2)) : "")));
    }

    Snapshot parseSnapshot(String raw) {
        return raw == null || raw.isEmpty() ? null : json.readValue(raw, Snapshot.class);
    }

    String eventJson(String type, long atMs, java.util.Map<String, Long> values) {
        return json.writeValueAsString(new StoredEvent(type, atMs, values == null ? java.util.Map.of() : values));
    }

    private String ttlMs() {
        return Long.toString(config.ttl().toMillis());
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private List<?> run(RedisScript<List> script, List<String> keys, Object... args) {
        List<?> result = redis.execute(script, keys, args);
        return result == null ? List.of() : result;
    }
}
