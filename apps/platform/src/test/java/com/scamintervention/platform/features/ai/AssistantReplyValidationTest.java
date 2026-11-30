package com.scamintervention.platform.features.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.scamintervention.platform.features.ai.grpc.v1.AssistantChatResponse;

/** P19 EC-2: what the adapter accepts from AssistantChat. */
class AssistantReplyValidationTest {

    @Test
    void aTrimmedAnswerWithUpToThreeShortSuggestionsIsAccepted() {
        AssistantReply reply = GrpcAiRiskAdapter.toAssistantReply(AssistantChatResponse.newBuilder()
                .setAnswer("  Trả lời  ").addSuggestions(" Một ").addSuggestions("Hai").addSuggestions("x".repeat(80)).build());
        assertThat(reply.answer()).isEqualTo("Trả lời");
        assertThat(reply.suggestions()).containsExactly("Một", "Hai", "x".repeat(80));
        assertThat(GrpcAiRiskAdapter.toAssistantReply(AssistantChatResponse.newBuilder().setAnswer("a".repeat(2000)).build())
                .suggestions()).isEmpty();
    }

    @Test
    void blankLongOrOverfullAnswersAreInvalid() {
        assertInvalid(AssistantChatResponse.newBuilder().setAnswer(" ").build());
        assertInvalid(AssistantChatResponse.newBuilder().setAnswer("a".repeat(2001)).build());
        assertInvalid(AssistantChatResponse.newBuilder().setAnswer("ok").addSuggestions("1").addSuggestions("2")
                .addSuggestions("3").addSuggestions("4").build());
        assertInvalid(AssistantChatResponse.newBuilder().setAnswer("ok").addSuggestions("x".repeat(81)).build());
        assertInvalid(AssistantChatResponse.newBuilder().setAnswer("ok").addSuggestions("  ").build());
    }

    private static void assertInvalid(AssistantChatResponse response) {
        assertThatThrownBy(() -> GrpcAiRiskAdapter.toAssistantReply(response))
                .isInstanceOf(GrpcAiRiskAdapter.InvalidAiResponseException.class);
    }
}
