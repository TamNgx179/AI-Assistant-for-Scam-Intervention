package com.scamintervention.platform.features.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.scamintervention.platform.features.transfer.Prechecks.Turn;
import com.scamintervention.platform.features.transfer.Prechecks.Verdict;
import org.junit.jupiter.api.Test;

/** P29 addendum, docs/spec.md rule 78: the server's verdict of the assistant's check. */
class PrecheckAssistantTest {

    static Turn asked(String flag, String answer) {
        return new Turn("Q", "Câu hỏi?", flag, answer, null, "");
    }

    @Test
    void oneRedFlagAnswerMakesTheVerdictRedFlag() {
        // "Người gọi có bảo bạn chuyển không?" red flag YES; "Bạn đã tự gọi lại người nhận chưa?" red flag NO.
        assertThat(PrecheckAssistant.verdictOf(List.of(asked("YES", "YES"), asked("NO", "YES"), asked("YES", "NO"))))
                .isEqualTo(Verdict.RED_FLAG);
        assertThat(PrecheckAssistant.verdictOf(List.of(asked("YES", "NO"), asked("NO", "NO"), asked("YES", "NO"))))
                .isEqualTo(Verdict.RED_FLAG);
        // A red flag wins over an unsure answer.
        assertThat(PrecheckAssistant.verdictOf(List.of(asked("YES", "UNSURE"), asked("YES", "YES")))).isEqualTo(Verdict.RED_FLAG);
    }

    @Test
    void unsureWithoutRedFlagIsUnsureAndCleanAnswersAreOk() {
        assertThat(PrecheckAssistant.verdictOf(List.of(asked("YES", "NO"), asked("NO", "UNSURE"), asked("YES", "NO"))))
                .isEqualTo(Verdict.UNSURE);
        assertThat(PrecheckAssistant.verdictOf(List.of(asked("YES", "NO"), asked("NO", "YES"), asked("YES", "NO"))))
                .isEqualTo(Verdict.OK);
        // A pending question (no answer yet) counts for nothing.
        assertThat(PrecheckAssistant.verdictOf(List.of(asked("YES", "NO"), asked("YES", null)))).isEqualTo(Verdict.OK);
    }

    @Test
    void thePlatformsOwnQuestionsAreThreeDistinctRedFlagYesQuestions() {
        assertThat(PrecheckAssistant.FALLBACK_QUESTIONS).hasSize(PrecheckAssistant.QUESTIONS);
        assertThat(PrecheckAssistant.FALLBACK_QUESTIONS).extracting(Turn::id).doesNotHaveDuplicates();
        assertThat(PrecheckAssistant.FALLBACK_QUESTIONS).allSatisfy(q -> {
            assertThat(q.flag()).isEqualTo("YES");
            assertThat(q.q()).endsWith("?");
        });
    }
}
