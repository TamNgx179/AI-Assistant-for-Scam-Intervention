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
    record Verdict(Lane lane, List<String> fired, Double amountVsBaseline, SessionEffect session, boolean chatHold) {

        Verdict(Lane lane, List<String> fired, Double amountVsBaseline, SessionEffect session) {
            this(lane, fired, amountVsBaseline, session, false);
        }
    }

    /** The sender's chat risk with this recipient (P18): HIGH, a recent MEDIUM, or nothing that counts. */
    enum ChatEffect {
        NONE,
        MEDIUM,
        HIGH
    }

    /**
     * Applies the chat signal after the rules (P18). It can only hold more: HIGH sends a green or grey
     * transfer to red, a recent MEDIUM holds a green or grey one. A transfer already red keeps its
     * own reason. No chat result changes nothing.
     */
    static Verdict withChat(Verdict verdict, ChatEffect chat) {
        if (chat == ChatEffect.NONE || verdict.lane() == Lane.RED) {
            return verdict;
        }
        Lane lane = chat == ChatEffect.HIGH ? Lane.RED : verdict.lane();
        return new Verdict(lane, verdict.fired(), verdict.amountVsBaseline(), verdict.session(), true);
    }

    /**
     * P28a (docs/spec.md rule 65): a transfer the user confirmed after the "Khoan đã" pause is never
     * released when it is created. A green or grey verdict becomes red with {@code PAUSE_<answer>};
     * a red one keeps its own reason and hold. {@code answer} null: no pause, nothing changes.
     */
    static Verdict withPause(Verdict verdict, String answer) {
        if (answer == null || verdict.lane() == Lane.RED) {
            return verdict;
        }
        List<String> fired = new ArrayList<>(verdict.fired());
        fired.add("PAUSE_" + answer);
        return new Verdict(Lane.RED, List.copyOf(fired), verdict.amountVsBaseline(), SessionEffect.NONE, verdict.chatHold());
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
        return evaluate(newRecipient, amountMinor, baseline, null, signals, config, session, false);
    }

    /**
     * P28a (docs/spec.md rules 61–63) adds two holds. {@code balanceMinor} is the sender's balance
     * before the transfer ({@code null}: unknown, the rule is skipped); {@code callSignal} is the
     * SIGNAL_CALL flag. Both rules only add to {@code fired}, so they can only send a transfer to red.
     */
    static Verdict evaluate(boolean newRecipient, long amountMinor, Double baseline, Long balanceMinor, SignalsDto signals,
            AppProperties.Transfer config, SessionScores.Score session, boolean callSignal) {
        List<String> fired = new ArrayList<>();
        if (callSignal && newRecipient && Boolean.TRUE.equals(signals.callActive())) {
            fired.add("CALL_ACTIVE_NEW_RECIPIENT");
        }
        if (balanceMinor != null && balanceMinor > 0 && amountMinor >= config.drainsBalanceRatio() * balanceMinor) {
            fired.add("DRAINS_BALANCE");
        }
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
