package com.scamintervention.platform.features.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.transfer.RiskScorecard.Level;
import com.scamintervention.platform.features.transfer.dto.SignalsDto;
import org.junit.jupiter.api.Test;

/** P29, docs/spec.md rules 71-73: the log-odds scorecard, its caps and its levels. */
class RiskScorecardTest {

    /** The defaults of application.yml (app.risk-score). */
    static final AppProperties.RiskScore CONFIG = new AppProperties.RiskScore(-3.0, 0.30, 0.70, Duration.ofMinutes(15), 20,
            new AppProperties.Caps(2.0, 2.5, 1.0),
            new AppProperties.Weights(1.2, 0.7, 0.4, 0.8, 1.5, 2.0, 1.3, 0.6, 0.9, 0.6, 0.4, 0.4, 0.3, 0.3),
            new AppProperties.Triggers(0.8, 0.5, 3, 3, 60_000, 2, Duration.ofMinutes(30)));
    static final long BALANCE = 10_000_000;
    static final SignalsDto CALM = new SignalsDto(20_000L, false, 0, 1, null, null);
    static final SignalsDto IN_CALL = new SignalsDto(20_000L, false, 0, 1, true, null);

    static RiskScorecard.Result score(boolean newRecipient, long amount, SignalsDto signals) {
        return RiskScorecard.score(new RiskScorecard.Inputs(newRecipient, amount, BALANCE, signals, false, true, true), CONFIG);
    }

    @Test
    void theThreeExamplesOfTheHandoff() {
        RiskScorecard.Result familiar = score(false, 100_000, CALM);
        assertThat(familiar.logit()).isCloseTo(-3.0, within(1e-9));
        assertThat(familiar.score()).isCloseTo(0.047, within(0.001));
        assertThat(familiar.level()).isEqualTo(Level.NONE);
        assertThat(familiar.topReasons()).isEmpty();

        RiskScorecard.Result callNew = score(true, 100_000, IN_CALL);
        assertThat(callNew.logit()).isCloseTo(-0.3, within(1e-9));
        assertThat(callNew.score()).isCloseTo(0.43, within(0.005));
        assertThat(callNew.level()).isEqualTo(Level.WARN);
        assertThat(callNew.topReasons()).containsExactly("CALL_ACTIVE", "NEW_RECIPIENT");
        assertThat(callNew.signals()).containsExactly("CALL_ACTIVE", "CALL_NEW_RECIPIENT", "NEW_RECIPIENT");

        RiskScorecard.Result drains = score(true, 8_000_000, IN_CALL);
        assertThat(drains.logit()).isCloseTo(1.0, within(1e-9));
        assertThat(drains.score()).isCloseTo(0.73, within(0.005));
        assertThat(drains.level()).isEqualTo(Level.HIGH);
        assertThat(drains.topReasons()).containsExactly("DRAINS_BALANCE", "CALL_ACTIVE");
    }

    @Test
    void anOrdinaryTransferToANewRecipientIsNone() {
        // Behaviour change of P29 (option A): a plain new recipient is about 0.10 and goes through.
        RiskScorecard.Result plain = score(true, 200_000, CALM);
        assertThat(plain.score()).isCloseTo(0.10, within(0.005));
        assertThat(plain.level()).isEqualTo(Level.NONE);
        // P28a's DRAINS_BALANCE alone with a new recipient: -3 + 0.8 + 1.3 = -0.9, still NONE.
        assertThat(score(true, 8_000_000, CALM).score()).isCloseTo(0.289, within(0.001));
        assertThat(score(true, 8_000_000, CALM).level()).isEqualTo(Level.NONE);
    }

    @Test
    void groupsAreCappedSoCorrelatedSignalsAreNotCountedTwice() {
        // call group: 1.2 + 0.7 + 0.4 = 2.3, capped at 2.0.
        SignalsDto callAndSensitive = new SignalsDto(20_000L, false, 0, 1, true, null, null, null, null, null, true);
        assertThat(score(true, 100_000, callAndSensitive).logit()).isCloseTo(-3.0 + 2.0 + 0.8, within(1e-9));
        // clumsy group: 0.6 + 0.4 + 0.4 + 0.3 = 1.7, capped at 1.0.
        SignalsDto clumsy = new SignalsDto(20_000L, true, 3, 1, null, null, 3, 60_000L, 2, null, null);
        assertThat(score(false, 100_000, clumsy).logit()).isCloseTo(-3.0 + 1.0, within(1e-9));
        // control group: screen shared earlier 1.5 (remote access is not collected yet).
        SignalsDto shared = new SignalsDto(20_000L, false, 0, 1, null, false, null, null, null, true, null);
        assertThat(score(false, 100_000, shared).logit()).isCloseTo(-1.5, within(1e-9));
        assertThat(score(false, 100_000, shared).topReasons()).containsExactly("SCREEN_SHARED");
    }

    @Test
    void unknownSignalsAddNothing() {
        SignalsDto unknown = new SignalsDto(20_000L, false, 0, 1, null, null, null, null, null, null, null);
        assertThat(score(false, 100_000, unknown).logit()).isCloseTo(-3.0, within(1e-9));
        // Unknown balance: ratio signals are skipped, never guessed.
        RiskScorecard.Result noBalance = RiskScorecard.score(
                new RiskScorecard.Inputs(false, 9_000_000, null, CALM, false, true, true), CONFIG);
        assertThat(noBalance.signals()).isEmpty();
        // Flags off: the call and screen fields are ignored.
        SignalsDto all = new SignalsDto(20_000L, false, 0, 1, true, null, null, null, null, true, true);
        RiskScorecard.Result flagsOff = RiskScorecard.score(
                new RiskScorecard.Inputs(true, 100_000, BALANCE, all, false, false, false), CONFIG);
        assertThat(flagsOff.signals()).containsExactly("NEW_RECIPIENT");
    }

    @Test
    void ratioAndRepeatSignalsHaveTheirBands() {
        assertThat(score(false, 7_999_999, CALM).signals()).containsExactly("LARGE_SHARE");
        assertThat(score(false, 8_000_000, CALM).signals()).containsExactly("DRAINS_BALANCE");
        assertThat(score(false, 4_999_999, CALM).signals()).isEmpty();
        RiskScorecard.Result rapid = RiskScorecard.score(
                new RiskScorecard.Inputs(true, 100_000, BALANCE, CALM, true, true, true), CONFIG);
        assertThat(rapid.signals()).containsExactly("NEW_RECIPIENT", "RAPID_NEW_PAYEES");
        assertThat(rapid.logit()).isCloseTo(-3.0 + 0.8 + 0.9, within(1e-9));
    }

    @Test
    void theLevelsFollowTheThresholds() {
        // Familiar, in a call, sensitive screen and screen shared earlier: -3 + 1.6 + 1.5 = 0.1 -> 0.52.
        SignalsDto many = new SignalsDto(20_000L, false, 0, 1, true, false, null, null, null, true, true);
        RiskScorecard.Result result = score(false, 100_000, many);
        assertThat(result.level()).isEqualTo(Level.WARN);
        assertThat(result.topReasons()).hasSize(RiskScorecard.MAX_REASONS).doesNotContain("CALL_NEW_RECIPIENT");
    }
}
