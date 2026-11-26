package com.scamintervention.platform.features.auth;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import com.scamintervention.platform.features.auth.dto.MeResponse;
import com.scamintervention.platform.features.auth.schema.UserEntity;
import com.scamintervention.platform.features.auth.schema.UserRepository;
import com.scamintervention.platform.features.featureflag.Feature;
import com.scamintervention.platform.features.featureflag.FeatureFlags;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** The caller's own avatar (set, remove) and reading anyone's avatar by account number. */
@Service
@Profile("api")
class AvatarService {

    /** What {@code GET /v1/accounts/{number}/avatar} serves. */
    record Avatar(byte[] jpeg, Instant updatedAt) {
    }

    private final UserRepository users;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final FeatureFlags features;

    AvatarService(UserRepository users, JdbcTemplate jdbc, TransactionTemplate transaction, FeatureFlags features) {
        this.features = features;
        this.users = users;
        this.jdbc = jdbc;
        this.transaction = transaction;
    }

    MeResponse set(UUID userId, String imageBase64) {
        features.require(Feature.AVATAR_UPLOAD);
        byte[] raw;
        try {
            raw = Base64.getMimeDecoder().decode(imageBase64);
        } catch (IllegalArgumentException notBase64) {
            throw AvatarImages.invalid();
        }
        byte[] jpeg = AvatarImages.normalize(raw);
        // Millisecond precision so the version in avatarUrl matches what Postgres stores.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        return transaction.execute(status -> {
            UserEntity user = ProfileService.load(users, userId);
            jdbc.update("""
                    insert into user_avatar (user_id, image, updated_at) values (?, ?, ?)
                    on conflict (user_id) do update set image = excluded.image, updated_at = excluded.updated_at""",
                    userId, jpeg, Timestamp.from(now));
            user.avatarChanged(now);
            return MeResponse.of(users.saveAndFlush(user));
        });
    }

    void remove(UUID userId) {
        transaction.executeWithoutResult(status -> {
            UserEntity user = ProfileService.load(users, userId);
            jdbc.update("delete from user_avatar where user_id = ?", userId);
            user.avatarChanged(null);
            users.saveAndFlush(user);
        });
    }

    Optional<Avatar> find(String accountNumber) {
        if (!AccountNumbers.isValid(accountNumber)) {
            return Optional.empty();
        }
        return jdbc.query("""
                select a.image, a.updated_at from user_avatar a join app_user u on u.id = a.user_id
                where u.account_number = ?""",
                rs -> rs.next() ? Optional.of(new Avatar(rs.getBytes(1), rs.getTimestamp(2).toInstant()))
                        : Optional.<Avatar>empty(),
                accountNumber);
    }
}
