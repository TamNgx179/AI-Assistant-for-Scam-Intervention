package com.scamintervention.platform.features.auth;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Names and numbers that must not be handed to someone else: a username given up by a rename or a
 * deletion is held for {@link #USERNAME_HOLD}, and the account number of a deleted account is
 * retired for good. Both stop a newcomer from posing as the previous owner.
 */
@Component
class Reservations {

    static final Duration USERNAME_HOLD = Duration.ofDays(30);

    private final JdbcTemplate jdbc;

    Reservations(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** True when {@code username} is held and {@code userId} (may be null) is not its previous owner. */
    boolean heldForOthers(String username, UUID userId, Instant now) {
        Integer count = jdbc.queryForObject("""
                select count(*) from username_hold
                where username = ? and released_at > ? and (user_id is null or user_id is distinct from ?)""",
                Integer.class, username, Timestamp.from(now), userId);
        return count != null && count > 0;
    }

    /** Holds {@code username} for 30 days; {@code previousOwner} null means nobody may reclaim it. */
    void holdUsername(String username, UUID previousOwner, Instant now) {
        jdbc.update("""
                insert into username_hold (username, user_id, released_at) values (?, ?, ?)
                on conflict (username) do update set user_id = excluded.user_id, released_at = excluded.released_at""",
                username, previousOwner, Timestamp.from(now.plus(USERNAME_HOLD)));
    }

    /** The previous owner takes a held name back, or a hold has expired: drop the row. */
    void releaseUsername(String username) {
        jdbc.update("delete from username_hold where username = ?", username);
    }

    boolean isRetired(String accountNumber) {
        Integer count = jdbc.queryForObject("select count(*) from retired_account_number where account_number = ?",
                Integer.class, accountNumber);
        return count != null && count > 0;
    }

    void retireAccountNumber(String accountNumber, Instant now) {
        jdbc.update("insert into retired_account_number (account_number, retired_at) values (?, ?) on conflict do nothing",
                accountNumber, Timestamp.from(now));
    }
}
