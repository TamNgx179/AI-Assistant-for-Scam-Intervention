package com.scamintervention.platform.features.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.scamintervention.platform.features.transfer.TransferTypes.Lane;
import com.scamintervention.platform.features.transfer.dto.PrecheckDtos.PrecheckResponse;
import com.scamintervention.platform.features.transfer.dto.SignalsDto;
import org.junit.jupiter.api.Test;

/**
 * P28a, docs/spec.md rule 64: facts the user recognises, at most two, one question, no thresholds.
 * P29: "drains the balance" comes from RiskScorecard (the last argument), no longer from a rule.
 */
class PauseQuestionsTest {

    static RiskRules.Verdict red(String... fired) {
        return new RiskRules.Verdict(Lane.RED, List.of(fired), null, RiskRules.SessionEffect.NONE);
    }

    static SignalsDto signals(boolean pasted, Boolean call) {
        return new SignalsDto(20_000L, pasted, 0, 1, call, null);
    }

    @Test
    void aCallComesFirstWithTheCallQuestion() {
        PrecheckResponse answer = PauseQuestions.pause(red(), true, signals(true, true), true, RiskRules.ChatEffect.NONE, true);
        assertThat(answer.pause()).isTrue();
        assertThat(answer.reasons()).containsExactly("CALL_ACTIVE", "NEW_RECIPIENT");
        assertThat(answer.question()).isEqualTo(PauseQuestions.CALL);
        // The P28a part alone carries no score.
        assertThat(answer.level()).isEqualTo("NONE");
        assertThat(answer.precheckId()).isNull();
    }

    @Test
    void eachScenarioHasItsOwnQuestion() {
        assertThat(PauseQuestions.pause(red(), true, signals(false, null), true, RiskRules.ChatEffect.HIGH, false).question())
                .isEqualTo(PauseQuestions.CHAT);
        assertThat(PauseQuestions.pause(red("NEW_RECIPIENT_WITH_PRESSURE"), true, signals(true, null), true,
                RiskRules.ChatEffect.NONE, false).question()).isEqualTo(PauseQuestions.PASTED);
        assertThat(PauseQuestions.pause(red(), false, signals(false, null), true, RiskRules.ChatEffect.NONE, true).question())
                .isEqualTo(PauseQuestions.LARGE);
        assertThat(PauseQuestions.pause(red("REPEATED_CONFIRM"), false, signals(false, null), true, RiskRules.ChatEffect.NONE,
                false)).satisfies(r -> {
                    assertThat(r.question()).isEqualTo(PauseQuestions.GUIDED);
                    assertThat(r.reasons()).containsExactly("UNUSUAL_ACTIVITY");
                });
    }

    @Test
    void aCallIsNotNamedWhenTheCallSignalIsOffOrUnknown() {
        assertThat(PauseQuestions.pause(red(), true, signals(false, true), false, RiskRules.ChatEffect.NONE, false).reasons())
                .doesNotContain("CALL_ACTIVE");
        assertThat(PauseQuestions.pause(red(), true, signals(false, null), true, RiskRules.ChatEffect.NONE, false).reasons())
                .containsExactly("NEW_RECIPIENT");
    }

    @Test
    void theAnswerNeverCarriesRuleNamesOrNumbers() {
        PrecheckResponse answer = PauseQuestions.pause(red("AMOUNT_ABOVE_BASELINE"), false, signals(false, null), true,
                RiskRules.ChatEffect.NONE, true);
        String all = String.join(" ", answer.reasons()) + " " + answer.question().text();
        assertThat(answer.reasons()).containsExactly("DRAINS_BALANCE", "LARGE_AMOUNT");
        assertThat(all).doesNotContain("AMOUNT_ABOVE_BASELINE", "0.8", "80", "%", "baseline");
        assertThat(answer.reasons()).hasSizeLessThanOrEqualTo(PauseQuestions.MAX_REASONS);
    }
}
