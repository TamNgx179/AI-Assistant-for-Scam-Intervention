package com.scamintervention.platform.features.payee;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.auth.AccountDirectory;
import com.scamintervention.platform.features.auth.AccountNumbers;
import com.scamintervention.platform.features.auth.DisplayNames;
import com.scamintervention.platform.features.payee.dto.PayeeResponse;
import com.scamintervention.platform.features.payee.schema.PayeeEntity;
import com.scamintervention.platform.features.payee.schema.PayeeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The saved-recipient list. At most {@link #MAX_PAYEES} per user, no duplicates, never yourself.
 * Saving someone here does not make them a familiar recipient; that comes from RELEASED transfers.
 */
@Service
@Profile("api")
class PayeeService {

    static final int MAX_PAYEES = 50;
    private static final Logger log = LoggerFactory.getLogger(PayeeService.class);

    private final PayeeRepository payees;
    private final AccountDirectory accounts;
    private final RedisRateLimiter rateLimiter;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final AppProperties.RateLimit limits;

    PayeeService(PayeeRepository payees, AccountDirectory accounts, RedisRateLimiter rateLimiter, JdbcTemplate jdbc,
            TransactionTemplate transaction, AppProperties properties) {
        this.payees = payees;
        this.accounts = accounts;
        this.rateLimiter = rateLimiter;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.limits = properties.auth().rateLimit();
    }

    List<PayeeResponse> list(UUID ownerId) {
        List<PayeeEntity> saved = payees.findByOwnerIdOrderByCreatedAtDesc(ownerId);
        Map<UUID, AccountDirectory.Account> recipients = accounts.findAll(saved.stream().map(PayeeEntity::getRecipientId).toList());
        return saved.stream()
                .filter(payee -> recipients.containsKey(payee.getRecipientId()))
                .map(payee -> response(payee, recipients.get(payee.getRecipientId())))
                .toList();
    }

    PayeeResponse add(UUID ownerId, String recipientQuery, String rawNickname) {
        rateLimiter.hit("payee-create-user", ownerId.toString(), limits.payeeCreatePerUser(), limits.window())
                .ifPresent(wait -> {
                    log.info("rate_limited bucket=payee-create-user");
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                            "Too many requests. Try again later.", wait);
                });
        String nickname = rawNickname == null ? null : DisplayNames.normalize(rawNickname).orElseThrow();
        AccountDirectory.Account recipient = switch (accounts.find(recipientQuery)) {
            case AccountDirectory.Lookup.Found found -> found.account();
            case AccountDirectory.Lookup.NotFound notFound -> throw new ApiException(HttpStatus.NOT_FOUND,
                    "ACCOUNT_NOT_FOUND", "No account matches this username or account number.");
            case AccountDirectory.Lookup.Invalid invalid -> throw new ApiException(HttpStatus.BAD_REQUEST,
                    "LOOKUP_QUERY_INVALID", "Enter a username, a 10-digit account number or scan a Fraud Detection QR code.");
        };
        if (recipient.id().equals(ownerId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PAYEE_SELF", "You cannot add yourself as a recipient.");
        }
        try {
            PayeeEntity saved = transaction.execute(status -> {
                // One writer per owner at a time, so the count below cannot be raced past 50.
                lockOwner(ownerId);
                if (payees.existsByOwnerIdAndRecipientId(ownerId, recipient.id())) {
                    throw exists();
                }
                if (payees.countByOwnerId(ownerId) >= MAX_PAYEES) {
                    throw new ApiException(HttpStatus.CONFLICT, "PAYEE_LIMIT_REACHED",
                            "You can save at most " + MAX_PAYEES + " recipients. Remove one first.");
                }
                return payees.saveAndFlush(new PayeeEntity(ownerId, recipient.id(), nickname, Instant.now()));
            });
            log.info("payee_added owner={} account={}", ownerId, AccountNumbers.mask(recipient.accountNumber()));
            return response(saved, recipient);
        } catch (DataIntegrityViolationException duplicate) {
            throw exists();
        }
    }

    void remove(UUID ownerId, UUID payeeId) {
        Integer deleted = transaction.execute(status -> payees.deleteOwned(payeeId, ownerId));
        if (deleted == null || deleted == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "PAYEE_NOT_FOUND", "This recipient is not in your list.");
        }
    }

    private void lockOwner(UUID ownerId) {
        long key = ownerId.getMostSignificantBits() ^ ownerId.getLeastSignificantBits();
        jdbc.query("select pg_advisory_xact_lock(?)", resultSet -> null, key);
    }

    private static PayeeResponse response(PayeeEntity payee, AccountDirectory.Account recipient) {
        return new PayeeResponse(payee.getId(), recipient.accountNumber(), recipient.username(), recipient.displayName(),
                payee.getNickname(), payee.getCreatedAt());
    }

    private static ApiException exists() {
        return new ApiException(HttpStatus.CONFLICT, "PAYEE_EXISTS", "This recipient is already in your list.");
    }
}
