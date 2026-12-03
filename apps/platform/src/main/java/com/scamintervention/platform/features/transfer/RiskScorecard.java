package com.scamintervention.platform.features.transfer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.transfer.dto.SignalsDto;

/**
 * P29 log-odds scorecard (naive Bayes / weight of evidence, docs/spec.md rules 71-79). Every signal
 * present adds its weight {@code ln(LR)}; correlated signals share a group whose total is capped, so
 * the independence assumption does not count them twice. {@code p = 1 / (1 + e^-logit)}. Unknown
 * signals ({@code null}) add nothing. No I/O and no AI: the same inputs always give the same result.
 */
final class RiskScorecard {

    enum Level {
        NONE,
        WARN,
        HIGH
    }

    /** What the server knows about one transfer. {@code balanceMinor} null: unknown, ratio signals skipped. */
    record Inputs(boolean newRecipient, long amountMinor, Long balanceMinor, SignalsDto signals, boolean rapidNewPayees,
            boolean callSignal, boolean screenSignal) {
    }

    /** One signal that fired: its code, its group (null when independent) and its weight. */
    record Contribution(String code, String group, double weight) {
    }

    /**
     * {@code topReasons}: at most two codes the user can recognise, highest weight first.
     * {@code signals}: every code that fired, for logs and audit (no values, no PII).
     */
    record Result(double logit, double score, Level level, List<Contribution> contributions, List<String> topReasons) {

        List<String> signals() {
            return contributions.stream().map(Contribution::code).toList();
        }
    }

    static final String CALL = "call";
    static final String CONTROL = "control";
    static final String CLUMSY = "clumsy";
    static final int MAX_REASONS = 2;
    /** Fired codes that are not facts a user recognises on their own (shown through their parts). */
    private static final Set<String> HIDDEN = Set.of("CALL_NEW_RECIPIENT");

    private RiskScorecard() {
    }

    static Result score(Inputs in, AppProperties.RiskScore config) {
        AppProperties.Weights w = config.weights();
        AppProperties.Triggers t = config.triggers();
        SignalsDto s = in.signals();
        List<Contribution> fired = new ArrayList<>();
        boolean inCall = in.callSignal() && Boolean.TRUE.equals(s.callActive());
        if (inCall) {
            fired.add(new Contribution("CALL_ACTIVE", CALL, w.callActive()));
            if (in.newRecipient()) {
                fired.add(new Contribution("CALL_NEW_RECIPIENT", CALL, w.callNewRecipient()));
            }
        }
        if (in.callSignal() && Boolean.TRUE.equals(s.sensitiveInCall())) {
            fired.add(new Contribution("SENSITIVE_IN_CALL", CALL, w.sensitiveInCall()));
        }
        if (in.newRecipient()) {
            fired.add(new Contribution("NEW_RECIPIENT", null, w.newRecipient()));
        }
        if (in.screenSignal() && Boolean.TRUE.equals(s.screenSharedEarlier())) {
            fired.add(new Contribution("SCREEN_SHARED", CONTROL, w.screenSharedEarlier()));
        }
        // remote_access_suspected (weight w.remoteAccess()) is not collected yet (P28b): always 0.
        Long balance = in.balanceMinor();
        if (balance != null && balance > 0) {
            double share = (double) in.amountMinor() / balance;
            if (share >= t.drainsRatio()) {
                fired.add(new Contribution("DRAINS_BALANCE", null, w.drainsBalance()));
            } else if (share >= t.largeShareRatio()) {
                fired.add(new Contribution("LARGE_SHARE", null, w.largeShare()));
            }
        }
        if (in.rapidNewPayees()) {
            fired.add(new Contribution("RAPID_NEW_PAYEES", null, w.rapidNewPayees()));
        }
        if (s.backgroundCount() != null && s.backgroundCount() >= t.backgroundCount()) {
            fired.add(new Contribution("APP_SWITCHING", CLUMSY, w.appSwitching()));
        }
        if (s.amountEdits() != null && s.amountEdits() >= t.amountEdits()) {
            fired.add(new Contribution("AMOUNT_EDITS", CLUMSY, w.amountEdits()));
        }
        boolean dwelt = s.confirmDwellMs() != null && s.confirmDwellMs() >= t.dwellMs();
        boolean wentBack = s.backtracks() != null && s.backtracks() >= t.backtracks();
        if (dwelt || wentBack) {
            fired.add(new Contribution("HESITATION", CLUMSY, w.hesitation()));
        }
        if (Boolean.TRUE.equals(s.accountPasted())) {
            fired.add(new Contribution("ACCOUNT_PASTED", CLUMSY, w.accountPasted()));
        }
        // night (weight w.night()) needs the user's usual hours (backlog): always 0.

        Map<String, Double> groups = new LinkedHashMap<>();
        double independent = 0;
        for (Contribution c : fired) {
            if (c.group() == null) {
                independent += c.weight();
            } else {
                groups.merge(c.group(), c.weight(), Double::sum);
            }
        }
        double grouped = 0;
        for (Map.Entry<String, Double> group : groups.entrySet()) {
            grouped += Math.min(group.getValue(), cap(group.getKey(), config.caps()));
        }
        double logit = config.intercept() + independent + grouped;
        double score = 1 / (1 + Math.exp(-logit));
        Level level = score >= config.highAt() ? Level.HIGH : score >= config.warnAt() ? Level.WARN : Level.NONE;
        Set<String> reasons = new LinkedHashSet<>();
        fired.stream().filter(c -> !HIDDEN.contains(c.code()))
                .sorted(Comparator.comparingDouble(Contribution::weight).reversed())
                .forEach(c -> reasons.add(c.code()));
        List<String> top = reasons.stream().limit(MAX_REASONS).toList();
        return new Result(logit, score, level, List.copyOf(fired), top);
    }

    private static double cap(String group, AppProperties.Caps caps) {
        return switch (group) {
            case CALL -> caps.call();
            case CONTROL -> caps.control();
            case CLUMSY -> caps.clumsy();
            default -> Double.MAX_VALUE;
        };
    }
}
