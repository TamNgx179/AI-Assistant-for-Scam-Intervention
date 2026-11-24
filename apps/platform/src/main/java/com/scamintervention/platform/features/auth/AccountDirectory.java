package com.scamintervention.platform.features.auth;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.scamintervention.platform.features.auth.schema.UserEntity;
import com.scamintervention.platform.features.auth.schema.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finds wallet accounts for other features (payees, later transfers) without exposing the auth
 * schema: callers get an {@link Account} view, never the entity or the repository.
 */
@Service
public class AccountDirectory {

    private final UserRepository users;

    AccountDirectory(UserRepository users) {
        this.users = users;
    }

    /** What another user may see of an account: no email, balance or role. */
    public record Account(UUID id, String accountNumber, String username, String displayName) {
        @Override
        public String toString() {
            return "Account[id=" + id + "]";
        }
    }

    /** How a recipient query was understood. */
    public sealed interface Lookup {
        record Found(Account account) implements Lookup {
        }

        record NotFound() implements Lookup {
        }

        record Invalid() implements Lookup {
        }
    }

    /**
     * Resolves what a user typed or scanned: our QR payload, a 10-digit account number, or a
     * username with or without a leading {@code @}.
     */
    @Transactional(readOnly = true)
    public Lookup find(String query) {
        if (query == null) {
            return new Lookup.Invalid();
        }
        String q = query.strip();
        Optional<String> fromQr = AccountNumbers.fromQr(q);
        if (fromQr.isPresent()) {
            return found(users.findByAccountNumber(fromQr.get()));
        }
        if (q.contains("://")) {
            // Some other QR (another app, a URL, a tampered payload): never guess an account from it.
            return new Lookup.Invalid();
        }
        if (q.chars().allMatch(Character::isDigit) && !q.isEmpty()) {
            return AccountNumbers.isValid(q) ? found(users.findByAccountNumber(q)) : new Lookup.Invalid();
        }
        String name = q.startsWith("@") ? q.substring(1) : q;
        // Reserved names are not valid for sign-up, so nobody owns them; looking one up is simply "not found".
        Optional<String> username = Usernames.normalize(name);
        if (username.isEmpty()) {
            return Usernames.RESERVED.contains(name.strip().toLowerCase(java.util.Locale.ROOT))
                    ? new Lookup.NotFound() : new Lookup.Invalid();
        }
        return found(users.findByUsername(username.get()));
    }

    @Transactional(readOnly = true)
    public Map<UUID, Account> findAll(Collection<UUID> ids) {
        return users.findAllById(ids).stream().map(AccountDirectory::view)
                .collect(Collectors.toMap(Account::id, Function.identity()));
    }

    private static Lookup found(Optional<UserEntity> user) {
        return user.<Lookup>map(u -> new Lookup.Found(view(u))).orElseGet(Lookup.NotFound::new);
    }

    static Account view(UserEntity user) {
        return new Account(user.getId(), user.getAccountNumber(), user.getUsername(), user.getDisplayName());
    }
}
