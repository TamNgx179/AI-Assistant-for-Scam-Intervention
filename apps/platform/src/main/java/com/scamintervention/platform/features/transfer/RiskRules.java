package com.scamintervention.platform.features.transfer;

import java.util.ArrayList;
import java.util.List;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.transfer.TransferTypes.Lane;
import com.scamintervention.platform.features.transfer.dto.SignalsDto;

/**
 * Fixed rules and lane choice (docs/spec.md rules 4–5), computed only from what the server knows:
 * whether the recipient is familiar, the sender's baseline and the clamped confirm signals. No I/O.
 */
final class RiskRules {

    /** The rules that fired (empty: none) and the resulting lane. */
    record Verdict(Lane lane, List<String> fired, Double amountVsBaseline) {
    }

    private RiskRules() {
    }

    static Verdict evaluate(boolean newRecipient, long amountMinor, Double baseline, SignalsDto signals,
            AppProperties.Transfer config) {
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
            return new Verdict(Lane.RED, List.copyOf(fired), ratio);
        }
        boolean withinBaseline = ratio != null && ratio <= config.greenAmountRatio();
        return new Verdict(!newRecipient && withinBaseline ? Lane.GREEN : Lane.GREY, List.of(), ratio);
    }
}
