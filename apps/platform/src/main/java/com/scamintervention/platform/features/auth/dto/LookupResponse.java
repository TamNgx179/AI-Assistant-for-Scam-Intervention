package com.scamintervention.platform.features.auth.dto;

import java.util.UUID;

import com.scamintervention.platform.features.auth.AccountDirectory;

/** What a sender sees of a recipient before sending: never email, balance, role or id. */
public record LookupResponse(String accountNumber, String username, String displayName, boolean self) {

    public static LookupResponse of(AccountDirectory.Account account, UUID callerId) {
        return new LookupResponse(account.accountNumber(), account.username(), account.displayName(),
                account.id().equals(callerId));
    }

    @Override
    public String toString() {
        return "LookupResponse[self=" + self + "]";
    }
}
