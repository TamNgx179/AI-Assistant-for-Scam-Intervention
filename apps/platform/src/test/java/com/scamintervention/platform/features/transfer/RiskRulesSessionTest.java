package com.scamintervention.platform.features.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import com.scamintervention.platform.features.ai.RiskLevel;
import com.scamintervention.platform.features.session.SessionScores.Score;
import com.scamintervention.platform.features.transfer.RiskRules.SessionEffect;
import com.scamintervention.platform.features.transfer.TransferTypes.Lane;
import com.scamintervention.platform.features.transfer.dto.SignalsDto;
import org.junit.jupiter.api.Test;

/** docs/spec.md rules 5 and 36 with a session score: it may only hold more, never release more. */
class RiskRulesSessionTest {

    static final SignalsDto CALM = RiskRulesTest.CALM;
    static final SignalsDto PASTED = new SignalsDto(20_000L, true, 0, 1, null, null);

    static Score score(RiskLevel level, boolean interrupt, boolean fresh) {
        return new Score(level, interrupt, interrupt ? Optional.of("q?") : Optional.empty(), fresh);
    }

    @Test
    void withoutASessionTheVerdictIsTheP12One() {
        RiskRules.Verdict verdict = RiskRules.evaluate(false, 100_000, 100_000.0, CALM, RiskRulesTest.CONFIG, null);
        assertThat(verdict.lane()).isEqualTo(Lane.GREEN);
        assertThat(verdict.session()).isEqualTo(SessionEffect.NONE);
        assertThat(RiskRules.evaluate(false, 100_000, 100_000.0, CALM, RiskRulesTest.CONFIG).lane()).isEqualTo(Lane.GREEN);
    }

    @Test
    void aFreshLowScoreKeepsAGreenTransferGreen() {
        assertThat(RiskRules.evaluate(false, 100_000, 100_000.0, CALM, RiskRulesTest.CONFIG, score(RiskLevel.LOW, false, true)).lane())
                .isEqualTo(Lane.GREEN);
    }

    @Test
    void aStaleOrMissingLowScoreCannotReleaseSoGreenBecomesGrey() {
        assertThat(RiskRules.evaluate(false, 100_000, 100_000.0, CALM, RiskRulesTest.CONFIG, score(RiskLevel.LOW, false, false)).lane())
                .isEqualTo(Lane.GREY);
    }

    @Test
    void aHighOrInterruptScoreSendsToRedEvenWhenStale() {
        for (boolean fresh : new boolean[] {true, false}) {
            RiskRules.Verdict high = RiskRules.evaluate(false, 100_000, 100_000.0, CALM, RiskRulesTest.CONFIG,
                    score(RiskLevel.HIGH, false, fresh));
            assertThat(high.lane()).isEqualTo(Lane.RED);
            assertThat(high.session()).isEqualTo(SessionEffect.RED);
            assertThat(high.fired()).isEmpty();
            RiskRules.Verdict interrupt = RiskRules.evaluate(true, 100_000, null, CALM, RiskRulesTest.CONFIG,
                    score(RiskLevel.LOW, true, fresh));
            assertThat(interrupt.session()).isEqualTo(SessionEffect.RED);
        }
    }

    @Test
    void theFixedRulesStillWinOverTheSessionScore() {
        RiskRules.Verdict verdict = RiskRules.evaluate(true, 100_000, null, PASTED, RiskRulesTest.CONFIG,
                score(RiskLevel.HIGH, true, true));
        assertThat(verdict.fired()).containsExactly("NEW_RECIPIENT_WITH_PRESSURE");
        assertThat(verdict.session()).isEqualTo(SessionEffect.NONE);
    }

    @Test
    void aFreshMediumScoreHoldsAGreyTransferButAStaleOneDoesNot() {
        assertThat(RiskRules.evaluate(true, 100_000, null, CALM, RiskRulesTest.CONFIG, score(RiskLevel.MEDIUM, false, true)).session())
                .isEqualTo(SessionEffect.HOLD);
        assertThat(RiskRules.evaluate(true, 100_000, null, CALM, RiskRulesTest.CONFIG, score(RiskLevel.MEDIUM, false, false)).session())
                .isEqualTo(SessionEffect.NONE);
    }

    @Test
    void aFreshLowScoreNeverReleasesAGreyTransferByItself() {
        RiskRules.Verdict verdict = RiskRules.evaluate(true, 100_000, null, CALM, RiskRulesTest.CONFIG, score(RiskLevel.LOW, false, true));
        assertThat(verdict.lane()).isEqualTo(Lane.GREY);
        assertThat(verdict.session()).as("Assess still decides (D-1)").isEqualTo(SessionEffect.NONE);
    }
}
