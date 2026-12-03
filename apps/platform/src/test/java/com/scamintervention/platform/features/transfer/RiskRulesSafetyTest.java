package com.scamintervention.platform.features.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.scamintervention.platform.features.transfer.TransferTypes.Lane;
import com.scamintervention.platform.features.transfer.dto.SignalsDto;
import org.junit.jupiter.api.Test;

/**
 * P28a, docs/spec.md rule 65: the hold after a pause, and that it can only hold more.
 * P29 (rule 75): the P28a holds "call with a new recipient" and "drains the balance" moved into
 * RiskScorecard (RiskScorecardTest); the fixed rules no longer fire on them.
 */
class RiskRulesSafetyTest {

    static final SignalsDto CALM = signals(null, null);

    static SignalsDto signals(Boolean call, Boolean screen) {
        return new SignalsDto(20_000L, false, 0, 1, call, screen);
    }

    static RiskRules.Verdict verdict(boolean newRecipient, long amount, Double baseline, SignalsDto signals) {
        return RiskRules.evaluate(newRecipient, amount, baseline, signals, RiskRulesTest.CONFIG, null);
    }

    @Test
    void aCallOrALargeShareOfTheBalanceIsNoLongerAFixedRule() {
        assertThat(verdict(true, 100_000, null, signals(true, null)).fired()).isEmpty();
        assertThat(verdict(true, 100_000, null, signals(true, null)).lane()).isEqualTo(Lane.GREY);
        assertThat(verdict(false, 9_000_000, 9_000_000.0, CALM).fired()).isEmpty();
        assertThat(verdict(false, 100_000, 100_000.0, signals(true, null)).lane()).isEqualTo(Lane.GREEN);
    }

    @Test
    void theRulesOfP12StayAsTheyWere() {
        assertThat(verdict(true, 100_000, null, new SignalsDto(20_000L, true, 0, 1, true, null)).fired())
                .containsExactly("NEW_RECIPIENT_WITH_PRESSURE");
        assertThat(verdict(false, 300_001, 100_000.0, signals(true, null)).fired()).containsExactly("AMOUNT_ABOVE_BASELINE");
    }

    @Test
    void aPausedTransferIsNeverGreenOrGreyAtCreation() {
        RiskRules.Verdict green = verdict(false, 100_000, 100_000.0, CALM);
        RiskRules.Verdict grey = verdict(true, 100_000, null, CALM);
        RiskRules.Verdict red = verdict(true, 100_000, null, new SignalsDto(20_000L, true, 0, 1, null, null));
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
    void aPauseOnlyEverHoldsMore() {
        // For every combination, a pause never gives a lower lane than the same transfer without it.
        for (boolean newRecipient : List.of(true, false)) {
            for (long amount : List.of(100_000L, 7_999_999L, 8_000_000L)) {
                for (Double baseline : java.util.Arrays.asList(null, 100_000.0, 8_000_000.0)) {
                    for (Boolean call : java.util.Arrays.asList(null, false, true)) {
                        Lane before = verdict(newRecipient, amount, baseline, signals(call, null)).lane();
                        for (String pause : java.util.Arrays.asList(null, "YES", "NO", "SKIPPED")) {
                            Lane after = RiskRules.withPause(verdict(newRecipient, amount, baseline, signals(call, null)), pause).lane();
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
