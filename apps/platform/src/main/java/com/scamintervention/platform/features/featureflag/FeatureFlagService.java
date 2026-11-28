package com.scamintervention.platform.features.featureflag;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.auth.AccountDirectory;
import com.scamintervention.platform.features.featureflag.dto.ChangeFlagRequest;
import com.scamintervention.platform.features.featureflag.dto.FlagChangeResponse;
import com.scamintervention.platform.features.featureflag.dto.FlagResponse;
import com.scamintervention.platform.features.featureflag.schema.FeatureFlagChangeEntity;
import com.scamintervention.platform.features.featureflag.schema.FeatureFlagChangeRepository;
import com.scamintervention.platform.features.featureflag.schema.FeatureFlagEntity;
import com.scamintervention.platform.features.featureflag.schema.FeatureFlagRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reads and switches feature flags for the review console. A switch updates the flag and writes
 * its history row in one transaction, and only applies to the version the admin saw.
 */
@Service
@Profile("api")
class FeatureFlagService {

    private static final Logger log = LoggerFactory.getLogger(FeatureFlagService.class);
    static final int MAX_HISTORY = 100;
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final FeatureFlagRepository flags;
    private final FeatureFlagChangeRepository changes;
    private final FeatureFlags state;
    private final AccountDirectory accounts;
    private final RedisRateLimiter rateLimiter;
    private final TransactionTemplate transaction;
    private final int changesPerMinute;

    FeatureFlagService(FeatureFlagRepository flags, FeatureFlagChangeRepository changes, FeatureFlags state,
            AccountDirectory accounts, RedisRateLimiter rateLimiter, TransactionTemplate transaction,
            AppProperties properties) {
        this.flags = flags;
        this.changes = changes;
        this.state = state;
        this.accounts = accounts;
        this.rateLimiter = rateLimiter;
        this.transaction = transaction;
        this.changesPerMinute = properties.auth().rateLimit().flagChangePerAdmin();
    }

    List<FlagResponse> list() {
        Map<String, FeatureFlagEntity> rows = flags.findAll().stream()
                .collect(Collectors.toMap(FeatureFlagEntity::getKey, Function.identity()));
        return Arrays.stream(Feature.values()).map(feature -> view(feature, rows.get(feature.name()))).toList();
    }

    List<FlagChangeResponse> history(int limit) {
        int size = Math.clamp(limit, 1, MAX_HISTORY);
        return changes.findAllByOrderByChangedAtDesc(Limit.of(size)).stream()
                .map(change -> new FlagChangeResponse(change.getKey(), change.isEnabled(), change.getReason(),
                        change.getActorEmail(), change.getChangedAt()))
                .toList();
    }

    FlagResponse change(String key, ChangeFlagRequest request, UUID adminId) {
        Feature feature = Feature.parse(key).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "FLAG_NOT_FOUND", "There is no feature flag with this key."));
        String reason = request.reason() == null ? "" : request.reason().strip();
        if (reason.length() < 3 || reason.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "FLAG_REASON_INVALID",
                    "Give a reason of 3 to 200 characters for this change.");
        }
        rateLimiter.hit("flag-change-admin", adminId.toString(), changesPerMinute, WINDOW).ifPresent(wait -> {
            log.info("rate_limited bucket=flag-change-admin");
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Try again later.", wait);
        });
        String actorEmail = accounts.emailOf(adminId).orElseThrow(() ->
                new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "A valid access token is required."));
        boolean wanted = request.enabled();
        FeatureFlagEntity saved;
        try {
            saved = transaction.execute(status -> {
                Instant now = Instant.now();
                FeatureFlagEntity row = flags.findById(feature.name())
                        .orElseGet(() -> new FeatureFlagEntity(feature.name(), feature.defaultEnabled(), now));
                if (row.getVersion() != request.expectedVersion()) {
                    throw versionConflict();
                }
                if (row.isEnabled() == wanted) {
                    return row;
                }
                row.change(wanted, adminId, now);
                FeatureFlagEntity stored = flags.saveAndFlush(row);
                changes.save(new FeatureFlagChangeEntity(feature.name(), wanted, reason, adminId, actorEmail, now));
                return stored;
            });
        } catch (OptimisticLockingFailureException | DataIntegrityViolationException concurrentChange) {
            // Another admin switched the same flag between our read and our write.
            throw versionConflict();
        }
        state.invalidate();
        log.info("feature_flag_changed feature={} enabled={} admin={} version={}", feature, saved.isEnabled(), adminId,
                saved.getVersion());
        return view(feature, saved);
    }

    private FlagResponse view(Feature feature, FeatureFlagEntity row) {
        if (row == null) {
            return new FlagResponse(feature.name(), feature.title(), feature.description(), feature.defaultEnabled(), 0,
                    null, null);
        }
        // The history keeps the email even after the admin account is deleted (updated_by becomes null).
        String updatedBy = changes.findFirstByKeyOrderByChangedAtDesc(row.getKey())
                .map(FeatureFlagChangeEntity::getActorEmail).orElse(null);
        return new FlagResponse(feature.name(), feature.title(), feature.description(), row.isEnabled(),
                row.getVersion(), row.getUpdatedAt(), updatedBy);
    }

    private static ApiException versionConflict() {
        return new ApiException(HttpStatus.CONFLICT, "FLAG_VERSION_CONFLICT",
                "Someone else changed this flag a moment ago. Reload and try again.");
    }
}
