package com.scamintervention.platform.features.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.scamintervention.platform.features.assistant.AssistantFallback.Topic;

/** P19 AC-3: the platform's own answers when the AI gives none. */
class AssistantFallbackTest {

    @Test
    void keywordsPickTheTopicWithOrWithoutAccents() {
        assertThat(AssistantFallback.topic("Họ đòi mã OTP")).isEqualTo(Topic.OTP);
        assertThat(AssistantFallback.topic("ho doi mat khau")).isEqualTo(Topic.OTP);
        assertThat(AssistantFallback.topic("Người gọi xưng là CÔNG AN")).isEqualTo(Topic.IMPERSONATION);
        assertThat(AssistantFallback.topic("tin nhắn từ ngân hàng")).isEqualTo(Topic.IMPERSONATION);
        assertThat(AssistantFallback.topic("việc nhẹ lương cao")).isEqualTo(Topic.JOB);
        assertThat(AssistantFallback.topic("đầu tư tiền ảo")).isEqualTo(Topic.INVESTMENT);
        assertThat(AssistantFallback.topic("vay online duyệt nhanh")).isEqualTo(Topic.LOAN);
        assertThat(AssistantFallback.topic("có nên bấm đường dẫn này")).isEqualTo(Topic.LINK);
        assertThat(AssistantFallback.topic("Lỡ chuyển tiền cho kẻ gian thì làm gì?")).isEqualTo(Topic.ALREADY_SENT);
        assertThat(AssistantFallback.topic("xin chào")).isEqualTo(Topic.GENERAL);
        assertThat(AssistantFallback.topic(null)).isEqualTo(Topic.GENERAL);
    }

    @Test
    void everyAnswerIsAdviceWithinTheLengthLimitAndNeverACertainVerdict() {
        for (Topic topic : Topic.values()) {
            String sample = switch (topic) {
                case OTP -> "otp";
                case IMPERSONATION -> "công an";
                case JOB -> "việc nhẹ";
                case INVESTMENT -> "đầu tư";
                case LOAN -> "vay";
                case LINK -> "link";
                case ALREADY_SENT -> "bị lừa";
                case GENERAL -> "chào";
            };
            AssistantFallback.Answer answer = AssistantFallback.answer(sample);
            assertThat(answer.topic()).isEqualTo(topic);
            assertThat(answer.text()).hasSizeLessThanOrEqualTo(2000).contains("lời khuyên chung");
            String plain = AssistantFallback.plain(answer.text());
            assertThat(plain).doesNotContain("chac chan la lua dao").doesNotContain("khong phai lua dao");
            assertThat(answer.suggestions()).hasSize(3).allSatisfy(s -> assertThat(s).hasSizeLessThanOrEqualTo(80));
        }
    }

    @Test
    void theUserReferenceIsOpaqueAndStable() {
        UUID user = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");
        assertThat(AssistantService.userRef(user)).hasSize(32).isEqualTo(AssistantService.userRef(user))
                .doesNotContain("0f8fad5b").isNotEqualTo(AssistantService.userRef(UUID.randomUUID()));
    }
}
