package com.scamintervention.platform.features.auth.dto;

import com.scamintervention.platform.features.auth.AccountDirectory;

/** One row of recipient search: what any user may see of another (no email, balance or id). */
public record SearchResult(String accountNumber, String username, String avatarUrl) {

    public static SearchResult of(AccountDirectory.Account account) {
        return new SearchResult(account.accountNumber(), account.username(), account.avatarUrl());
    }
}
