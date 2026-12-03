package com.scamintervention.platform.features.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.scamintervention.platform.features.transfer.TransferTypes.Lane;
import com.scamintervention.platform.features.transfer.dto.SignalsDto;
import org.junit.jupiter.api.Test;

/** P28a, docs/spec.md rules 61, 63 and 65: the new holds, and that they can only hold more. */
class RiskRulesSafetyTest {

    static final SignalsDto CALM = signals(null, null);
    static final long BALANCE = 10_000_000;

    static SignalsDto signals(Boolean call, Boolean screen) {
        return new SignalsDto(20_000L, false, 0, 1, call, screen);
    }

    static RiskRules.Verdict verdict(boolean newRecipient, long amount, Double baseline, Long balance, SignalsDto signals,
            boolean callSignal) {
        return RiskRules.evaluate(newRecipient, amount, baseline, balance, signals, RiskRulesTest.CONFIG, null, callSignal);
    }

    @Test
    void aCallWithANewRecipientIsRedOnlyWhenTheCallIsKnownToBeActive() {
        assertThat(verdict(true, 100_000, null, BALANCE, signals(true, null), true).fired()).containsExactly("CALL_ACTIVE_NEW_RECIPIENT");
        assertThat(verdict(true, 100_000, null, BALANCE, signals(true, null), true).lane()).isEqualTo(Lane.RED);
        // EC-1: unknown (null) or no call never counts.
        assertThat(verdict(true, 100_000, null, BALANCE, signals(null, null), true).fired()).isEmpty();
        assertThat(verdict(true, 100_000, null, BALANCE, signals(false, null), true).fired()).isEmpty();
        // A familiar recipient during a call stays as it was.
        assertThat(verdict(false, 100_000, 100_000.0, BALANCE, signals(true, null), true).lane()).isEqualTo(Lane.GREEN);
        // EC-6: flag SIGNAL_CALL off ignores the field.
        assertThat(verdict(true, 100_000, null, BALANCE, signals(true, null), false).fired()).isEmpty();
    }

    @Test
    void drainingTheBalanceIsRedFromEightyPercentForAnyRecipient() {
        assertThat(verdict(false, 8_000_000, 8_000_000.0, BALANCE, CALM, true).fired()).containsExactly("DRAINS_BALANCE");
        assertThat(verdict(false, 7_999_999, 7_999_999.0, BALANCE, CALM, true).fired()).isEmpty();
        assertThat(verdict(false, 7_999_999, 7_999_999.0, BALANCE, CALM, true).lane()).isEqualTo(Lane.GREEN);
        assertThat(verdict(true, 10_000_000, null, BALANCE, CALM, true).fired()).containsExactly("DRAINS_BALANCE");
        // Unknown balance: the rule is skipped, never guessed.
        assertThat(verdict(false, 8_000_000, 8_000_000.0, null, CALM, true).fired()).isEmpty();
        assertThat(verdict(false, 8_000_000, 8_000_000.0, 0L, CALM, true).fired()).isEmpty();
    }

    @Test
    void bothRulesAreNamedTogetherInCheckOrder() {
        assertThat(verdict(true, 9_000_000, null, BALANCE, signals(true, null), true).fired())
                .containsExactly("CALL_ACTIVE_NEW_RECIPIENT", "DRAINS_BALANCE");
    }

    @Test
    void theOldOverloadKeepsItsBehaviour() {
        // Rules 4-5 callers that pass no balance and no call flag get exactly the previous verdicts.
        assertThat(RiskRules.evaluate(true, 100_000, null, signals(true, null), RiskRulesTest.CONFIG).lane()).isEqualTo(Lane.GREY);
        assertThat(RiskRules.evaluate(false, 150_000, 100_000.0, CALM, RiskRulesTest.CONFIG).lane()).isEqualTo(Lane.GREEN);
    }

    @Test
    void aPausedTransferIsNeverGreenOrGreyAtCreation() {
        RiskRules.Verdict green = verdict(false, 100_000, 100_000.0, BALANCE, CALM, true);
        RiskRules.Verdict grey = verdict(true, 100_000, null, BALANCE, CALM, true);
        RiskRules.Verdict red = verdict(true, 100_000, null, BALANCE, signals(true, null), true);
        assertThat(green.lane()).isEqualTo(Lane.GREEN);
        assertThat(grey.lane()).isEqualTo(Lane.GREY);
        assertThat(RiskRules.withPause(green, "NO").lane()).isEqualTo(Lane.RED);
        assertThat(RiskRules.withPause(green, "NO").fired()).containsExactly("PAUSE_NO");
        assertThat(RiskRules.withPause(grey, "SKIPPED").fired()).containsExactly("PAUSE_SKIPPED");
        // A red verdict keeps its own reason; no answer changes nothing.
        assertThat(RiskRules.withPause(red, "YES")).isSameAs(red);
        assertThat(RiskRules.withPause(green, null)).isSameAs(green);
    }

    @Test
    void theNewInputsOnlyEverHoldMore() {
        // AC-8: for every combination, adding a call, a large share of the balance or a pause never
        // gives a lower lane than the same transfer without them.
        List<Boolean> calls = java.util.Arrays.asList(null, false, true);
        for (boolean newRecipient : List.of(true, false)) {
            for (long amount : List.of(100_000L, 7_999_999L, 8_000_000L)) {
                for (Double baseline : java.util.Arrays.asList(null, 100_000.0, 8_000_000.0)) {
                    Lane before = RiskRules.evaluate(newRecipient, amount, baseline, CALM, RiskRulesTest.CONFIG).lane();
                    for (Boolean call : calls) {
                        for (String pause : java.util.Arrays.asList(null, "YES", "NO", "SKIPPED")) {
                            Lane after = RiskRules.withPause(verdict(newRecipient, amount, baseline, BALANCE, signals(call, null), true),
                                    pause).lane();
                            assertThat(rank(after)).as("%s %s %s %s %s", newRecipient, amount, baseline, call, pause)
                                    .isGreaterThanOrEqualTo(rank(before));
                        }
                    }
                }
            }
        }
    }

    private static int rank(Lane lane) {
        return switch (lane) {
            case GREEN -> 0;
            case GREY -> 1;
            case RED -> 2;
        };
    }
}
