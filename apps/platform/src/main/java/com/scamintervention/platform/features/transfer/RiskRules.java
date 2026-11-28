package com.scamintervention.platform.features.transfer;

import java.util.ArrayList;
import java.util.List;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.ai.RiskLevel;
import com.scamintervention.platform.features.session.SessionScores;
import com.scamintervention.platform.features.transfer.TransferTypes.Lane;
import com.scamintervention.platform.features.transfer.dto.SignalsDto;

/**
 * Fixed rules and lane choice (docs/spec.md rules 4–5), computed only from what the server knows:
 * whether the recipient is familiar, the sender's baseline and the clamped confirm signals. No I/O.
 */
final class RiskRules {

    /** The rules that fired (empty: none) and the resulting lane. */
    record Verdict(Lane lane, List<String> fired, Double amountVsBaseline, SessionEffect session) {
    }

    /** Whether the session score decided the lane's outcome (docs/spec.md rules 5 and 36). */
    enum SessionEffect {
        /** The session score changed nothing. */
        NONE,
        /** A HIGH or interrupt score sent the transfer to red. */
        RED,
        /** A fresh MEDIUM score holds a grey transfer without asking the AI. */
        HOLD
    }

    private RiskRules() {
    }

    static Verdict evaluate(boolean newRecipient, long amountMinor, Double baseline, SignalsDto signals,
            AppProperties.Transfer config) {
        return evaluate(newRecipient, amountMinor, baseline, signals, config, null);
    }

    /**
     * {@code session} is the score of the session the app named, or null. It can only hold more:
     * a HIGH or interrupt score (even a stale one) sends the transfer to red; a fresh LOW score
     * is needed, besides the usual conditions, to release one.
     */
    static Verdict evaluate(boolean newRecipient, long amountMinor, Double baseline, SignalsDto signals,
            AppProperties.Transfer config, SessionScores.Score session) {
        List<String> fired = new ArrayList<>();
        boolean fastConfirm = signals.msFromOpenToConfirm() < config.fastConfirmMs();
        boolean background = signals.backgroundCount() >= config.backgroundCountHold();
        if (newRecipient && (signals.accountPasted() || fastConfirm || background)) {
            fired.add("NEW_RECIPIENT_WITH_PRESSURE");
        }
        Double ratio = baseline == null || baseline <= 0 ? null : amountMinor / baseline;
        if (ratio != null && ratio > config.amountVsBaselineHold()) {
            fired.add("AMOUNT_ABOVE_BASELINE");
        }
        if (signals.confirmAttempts() >= config.confirmAttemptsHold()) {
            fired.add("REPEATED_CONFIRM");
        }
        if (!fired.isEmpty()) {
            return new Verdict(Lane.RED, List.copyOf(fired), ratio, SessionEffect.NONE);
        }
        if (session != null && (session.level() == RiskLevel.HIGH || session.interrupt())) {
            return new Verdict(Lane.RED, List.of(), ratio, SessionEffect.RED);
        }
        boolean withinBaseline = ratio != null && ratio <= config.greenAmountRatio();
        boolean baseGreen = !newRecipient && withinBaseline;
        boolean sessionAllowsGreen = session == null || (session.fresh() && session.level() == RiskLevel.LOW);
        if (baseGreen && sessionAllowsGreen) {
            return new Verdict(Lane.GREEN, List.of(), ratio, SessionEffect.NONE);
        }
        boolean holdBySession = session != null && session.fresh() && session.level() == RiskLevel.MEDIUM;
        return new Verdict(Lane.GREY, List.of(), ratio, holdBySession ? SessionEffect.HOLD : SessionEffect.NONE);
    }
}
