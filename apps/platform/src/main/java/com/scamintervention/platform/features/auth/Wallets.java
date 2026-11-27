package com.scamintervention.platform.features.auth;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.scamintervention.platform.common.security.Role;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Wallet balances for the transfer feature, without exposing the auth schema. Money only moves
 * through {@link #move}: both accounts are updated in ascending id order (so two opposite
 * transfers cannot deadlock) and the debit is conditional, so a balance never goes below zero
 * even when several transfers race for the same money.
 */
@Service
public class Wallets {

    /** Balances right after a move. */
    public record Moved(long senderBalanceAfter, long recipientBalanceAfter) {
    }

    private final JdbcTemplate jdbc;

    Wallets(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Current balance, or empty when the account does not exist (deleted). */
    @Transactional(readOnly = true)
    public Optional<Long> balanceOf(UUID userId) {
        List<Long> rows = jdbc.queryForList("SELECT balance_minor FROM app_user WHERE id = ?", Long.class, userId);
        return rows.stream().findFirst();
    }

    /** True for a wallet account that may receive money (role USER); staff accounts never can. */
    @Transactional(readOnly = true)
    public boolean canReceive(UUID userId) {
        List<String> roles = jdbc.queryForList("SELECT role FROM app_user WHERE id = ?", String.class, userId);
        return roles.size() == 1 && Role.USER.name().equals(roles.get(0));
    }

    /**
     * Moves {@code amount} from {@code fromId} to {@code toId} inside the caller's transaction.
     * Empty when the sender no longer has enough (nothing is changed then, but the caller must still
     * roll back if it already wrote other rows).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Moved> move(UUID fromId, UUID toId, long amount) {
        if (amount <= 0 || fromId.equals(toId)) {
            throw new IllegalArgumentException("invalid move");
        }
        Long senderAfter;
        Long recipientAfter;
        if (fromId.compareTo(toId) < 0) {
            senderAfter = debit(fromId, amount);
            if (senderAfter == null) {
                return Optional.empty();
            }
            recipientAfter = credit(toId, amount);
        } else {
            recipientAfter = credit(toId, amount);
            senderAfter = debit(fromId, amount);
            if (senderAfter == null) {
                // The credit above is undone by the caller's rollback.
                return Optional.empty();
            }
        }
        if (recipientAfter == null) {
            throw new IllegalStateException("recipient account vanished during the move");
        }
        return Optional.of(new Moved(senderAfter, recipientAfter));
    }

    private Long debit(UUID userId, long amount) {
        List<Long> rows = jdbc.queryForList("UPDATE app_user SET balance_minor = balance_minor - ?, updated_at = now() "
                + "WHERE id = ? AND balance_minor >= ? RETURNING balance_minor", Long.class, amount, userId, amount);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Long credit(UUID userId, long amount) {
        List<Long> rows = jdbc.queryForList("UPDATE app_user SET balance_minor = balance_minor + ?, updated_at = now() "
                + "WHERE id = ? RETURNING balance_minor", Long.class, amount, userId);
        return rows.isEmpty() ? null : rows.get(0);
    }
}
