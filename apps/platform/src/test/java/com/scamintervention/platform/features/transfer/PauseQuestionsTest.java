package com.scamintervention.platform.features.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.scamintervention.platform.features.transfer.TransferTypes.Lane;
import com.scamintervention.platform.features.transfer.dto.PrecheckDtos.PrecheckResponse;
import com.scamintervention.platform.features.transfer.dto.SignalsDto;
import org.junit.jupiter.api.Test;

/** P28a, docs/spec.md rule 64: facts the user recognises, at most two, one question, no thresholds. */
class PauseQuestionsTest {

    static RiskRules.Verdict red(String... fired) {
        return new RiskRules.Verdict(Lane.RED, List.of(fired), null, RiskRules.SessionEffect.NONE);
    }

    static SignalsDto signals(boolean pasted, Boolean call) {
        return new SignalsDto(20_000L, pasted, 0, 1, call, null);
    }

    @Test
    void aCallComesFirstWithTheCallQuestion() {
        PrecheckResponse answer = PauseQuestions.pause(red("CALL_ACTIVE_NEW_RECIPIENT", "DRAINS_BALANCE"), true, signals(true, true),
                true, RiskRules.ChatEffect.NONE);
        assertThat(answer.pause()).isTrue();
        assertThat(answer.reasons()).containsExactly("CALL_ACTIVE", "NEW_RECIPIENT");
        assertThat(answer.question()).isEqualTo(PauseQuestions.CALL);
    }

    @Test
    void eachScenarioHasItsOwnQuestion() {
        assertThat(PauseQuestions.pause(red(), true, signals(false, null), true, RiskRules.ChatEffect.HIGH).question())
                .isEqualTo(PauseQuestions.CHAT);
        assertThat(PauseQuestions.pause(red("NEW_RECIPIENT_WITH_PRESSURE"), true, signals(true, null), true, RiskRules.ChatEffect.NONE)
                .question()).isEqualTo(PauseQuestions.PASTED);
        assertThat(PauseQuestions.pause(red("DRAINS_BALANCE"), false, signals(false, null), true, RiskRules.ChatEffect.NONE).question())
                .isEqualTo(PauseQuestions.LARGE);
        assertThat(PauseQuestions.pause(red("REPEATED_CONFIRM"), false, signals(false, null), true, RiskRules.ChatEffect.NONE))
                .satisfies(r -> {
                    assertThat(r.question()).isEqualTo(PauseQuestions.GUIDED);
                    assertThat(r.reasons()).containsExactly("UNUSUAL_ACTIVITY");
                });
    }

    @Test
    void aCallIsNotNamedWhenTheCallSignalIsOffOrUnknown() {
        assertThat(PauseQuestions.pause(red(), true, signals(false, true), false, RiskRules.ChatEffect.NONE).reasons())
                .doesNotContain("CALL_ACTIVE");
        assertThat(PauseQuestions.pause(red(), true, signals(false, null), true, RiskRules.ChatEffect.NONE).reasons())
                .containsExactly("NEW_RECIPIENT");
    }

    @Test
    void theAnswerNeverCarriesRuleNamesOrNumbers() {
        PrecheckResponse answer = PauseQuestions.pause(red("AMOUNT_ABOVE_BASELINE", "DRAINS_BALANCE"), false, signals(false, null), true,
                RiskRules.ChatEffect.NONE);
        String all = String.join(" ", answer.reasons()) + " " + answer.question().text();
        assertThat(all).doesNotContain("AMOUNT_ABOVE_BASELINE", "0.8", "80", "%", "baseline");
        assertThat(answer.reasons()).hasSizeLessThanOrEqualTo(PauseQuestions.MAX_REASONS);
    }
}
