package com.scamintervention.platform.features.ai;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.ai.grpc.v1.AssessRequest;
import com.scamintervention.platform.features.ai.grpc.v1.AssessResponse;
import com.scamintervention.platform.features.ai.grpc.v1.RiskServiceGrpc;
import com.scamintervention.platform.features.ai.grpc.v1.ScoreSessionRequest;
import com.scamintervention.platform.features.ai.grpc.v1.ScoreSessionResponse;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Replaces ai-service with an in-process gRPC server whose Assess answer a test chooses. The real
 * {@link GrpcAiRiskAdapter} (deadline, breaker, bulkhead, validation) sits in front of it, so a
 * slow, failing or malformed answer reaches the transfer code exactly as in production.
 */
@TestConfiguration(proxyBeanMethods = false)
public class ScriptedAiConfig {

    public enum DialogueMode { AUTO, NEXT, RELEASE, CANCEL, UNSURE, ERROR, INVALID }

    /** How the scripted ai-service answers Assess. */
    public enum Mode {
        LOW,
        MEDIUM_WITH_QUESTION,
        SLOW,
        UNAVAILABLE,
        INVALID
    }

    /** How the scripted ai-service answers ScoreSession. */
    public enum SessionMode {
        LOW,
        MEDIUM,
        HIGH_WITH_QUESTION,
        SLOW,
        UNAVAILABLE
    }

    public static final String SESSION_QUESTION = "Co ai dang huong dan ban chuyen khoan luc nay khong?";
    public static final String QUESTION = "Bạn có quen người nhận này ngoài đời không?";

    /** Shared by every test of the context; tests set {@link #mode} before acting. */
    public static final ScriptedRiskService SERVICE = new ScriptedRiskService();

    private final String name = "scripted-ai-" + UUID.randomUUID();

    @Bean(destroyMethod = "shutdownNow")
    Server scriptedAiServer() throws IOException {
        return InProcessServerBuilder.forName(name).addService(SERVICE).build().start();
    }

    @Bean(destroyMethod = "shutdownNow")
    ManagedChannel scriptedAiChannel(Server scriptedAiServer) {
        return InProcessChannelBuilder.forName(name).build();
    }

    @Bean
    @Primary
    AiRiskPort scriptedAiRiskPort(ManagedChannel scriptedAiChannel, AppProperties properties) {
        return new ThreadRecordingPort(new GrpcAiRiskAdapter(scriptedAiChannel, properties.ai()));
    }

    /** Names of the threads that called {@link AiRiskPort#scoreSession}, newest last. */
    public static final java.util.Queue<String> SCORE_SESSION_THREADS = new java.util.concurrent.ConcurrentLinkedQueue<>();

    /** Delegates to the real adapter and records which thread asked for a session score. */
    static final class ThreadRecordingPort implements AiRiskPort {
        private final AiRiskPort delegate;

        ThreadRecordingPort(AiRiskPort delegate) {
            this.delegate = delegate;
        }

        @Override
        public AiResult<SessionScore> scoreSession(ScoreSessionQuery query) {
            SCORE_SESSION_THREADS.add(Thread.currentThread().getName());
            return delegate.scoreSession(query);
        }

        @Override
        public AiResult<Assessment> assess(AssessQuery query) {
            return delegate.assess(query);
        }

        @Override
        public AiResult<ConverseReply> converse(ConverseQuery query) {
            return delegate.converse(query);
        }

        @Override
        public AiResult<ConversationRisk> analyzeConversation(ConversationQuery query) {
            return delegate.analyzeConversation(query);
        }

        @Override
        public AiResult<AssistantReply> assistantChat(AssistantQuery query) {
            return delegate.assistantChat(query);
        }

        @Override
        public void warmUp() {
            delegate.warmUp();
        }
    }

    public static final class ScriptedRiskService extends RiskServiceGrpc.RiskServiceImplBase {

        public volatile DialogueMode dialogueMode = DialogueMode.AUTO;
        public volatile long dialogueDelayMillis;
        public final AtomicInteger converseCalls = new AtomicInteger();
        /** P21: the last ConverseRequest, to check what the platform sends (hold reason, history). */
        public final AtomicReference<com.scamintervention.platform.features.ai.grpc.v1.ConverseRequest> lastConverse =
                new AtomicReference<>();

        @Override
        public void converse(com.scamintervention.platform.features.ai.grpc.v1.ConverseRequest request,
                StreamObserver<com.scamintervention.platform.features.ai.grpc.v1.ConverseResponse> observer) {
            converseCalls.incrementAndGet();
            lastConverse.set(request);
            DialogueMode selected = dialogueMode;
            try { Thread.sleep(dialogueDelayMillis); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            if (selected == DialogueMode.ERROR) {
                observer.onError(Status.UNAVAILABLE.asRuntimeException());
                return;
            }
            var response = com.scamintervention.platform.features.ai.grpc.v1.ConverseResponse.newBuilder();
            if (selected == DialogueMode.INVALID) {
                observer.onNext(response.build());
                observer.onCompleted();
                return;
            }
            boolean next = selected == DialogueMode.NEXT || (selected == DialogueMode.AUTO && request.getTurnSeq() < 2);
            if (next) response.setNextQuestion("Bạn đã tự xác minh người nhận chưa?");
            else {
                var recommendation = switch (selected) {
                    case CANCEL -> com.scamintervention.platform.features.ai.grpc.v1.Recommendation.RECOMMENDATION_CANCEL_SUGGESTED;
                    case UNSURE -> com.scamintervention.platform.features.ai.grpc.v1.Recommendation.RECOMMENDATION_UNSURE;
                    default -> com.scamintervention.platform.features.ai.grpc.v1.Recommendation.RECOMMENDATION_RELEASE_OK;
                };
                response.setClose(com.scamintervention.platform.features.ai.grpc.v1.Close.newBuilder().setRecommendation(recommendation));
            }
            observer.onNext(response.build());
            observer.onCompleted();
        }

        public volatile Mode mode = Mode.LOW;
        public final AtomicInteger assessCalls = new AtomicInteger();

        /** P18: how AnalyzeConversation answers, how often it was called and what it last received. */
        public volatile com.scamintervention.platform.features.ai.grpc.v1.RiskLevel chatLevel =
                com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_LOW;
        public volatile boolean chatFails;
        public final AtomicInteger analyzeCalls = new AtomicInteger();
        public final java.util.Queue<com.scamintervention.platform.features.ai.grpc.v1.AnalyzeConversationRequest> analyzeRequests =
                new java.util.concurrent.ConcurrentLinkedQueue<>();

        @Override
        public void analyzeConversation(com.scamintervention.platform.features.ai.grpc.v1.AnalyzeConversationRequest request,
                StreamObserver<com.scamintervention.platform.features.ai.grpc.v1.AnalyzeConversationResponse> observer) {
            analyzeCalls.incrementAndGet();
            analyzeRequests.add(request);
            if (chatFails) {
                observer.onError(Status.UNAVAILABLE.asRuntimeException());
                return;
            }
            observer.onNext(com.scamintervention.platform.features.ai.grpc.v1.AnalyzeConversationResponse.newBuilder()
                    .setRiskLevel(chatLevel).addReasonCodes("SCRIPTED").build());
            observer.onCompleted();
        }
        /** P19: how AssistantChat answers. */
        public enum AssistantMode { OK, SLOW, ERROR, BLANK, TOO_LONG, TOO_MANY_SUGGESTIONS }

        public static final String ASSISTANT_ANSWER = "Đây là câu trả lời thử của trợ lý.";
        public static final String CHECK_GREETING = "Mình hỏi nhanh 3 câu nhé.";
        public static final String CHECK_BRIDGE = "Cảm ơn bạn.";
        public volatile AssistantMode assistantMode = AssistantMode.OK;
        public volatile long assistantDelayMillis = 9000;
        public final AtomicInteger assistantCalls = new AtomicInteger();
        public final java.util.Queue<com.scamintervention.platform.features.ai.grpc.v1.AssistantChatRequest> assistantRequests =
                new java.util.concurrent.ConcurrentLinkedQueue<>();

        @Override
        public void assistantChat(com.scamintervention.platform.features.ai.grpc.v1.AssistantChatRequest request,
                StreamObserver<com.scamintervention.platform.features.ai.grpc.v1.AssistantChatResponse> observer) {
            assistantCalls.incrementAndGet();
            assistantRequests.add(request);
            var response = com.scamintervention.platform.features.ai.grpc.v1.AssistantChatResponse.newBuilder()
                    .setAnswer(ASSISTANT_ANSWER).addSuggestions("Hỏi tiếp 1").addSuggestions("Hỏi tiếp 2");
            if (request.getCheckMode()) {
                // P29 addendum: questions Q1..Q3, a "yes" is the red flag; a typed answer is read by keyword.
                int asked = request.getAskedIdsCount();
                String typed = request.getMessage().toLowerCase(java.util.Locale.ROOT);
                response = com.scamintervention.platform.features.ai.grpc.v1.AssistantChatResponse.newBuilder()
                        .setAnswer(asked == 0 ? CHECK_GREETING : CHECK_BRIDGE).setSource(asked == 0 ? "PRESET" : "LLM");
                if (asked < 3) {
                    response.setQuestionId("Q" + (asked + 1)).setQuestion("Câu hỏi số " + (asked + 1) + "?").setQuestionRedFlag("YES");
                }
                if (asked > 0 && request.getChoice().isEmpty()) {
                    response.setClassified(typed.startsWith("có") || typed.startsWith("ừ") ? "YES"
                            : typed.startsWith("không") ? "NO" : "UNSURE");
                }
            }
            switch (assistantMode) {
                case OK -> { }
                case SLOW -> {
                    try { Thread.sleep(assistantDelayMillis); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                }
                case ERROR -> {
                    observer.onError(Status.INTERNAL.asRuntimeException());
                    return;
                }
                case BLANK -> response.setAnswer("   ");
                case TOO_LONG -> response.setAnswer("a".repeat(2001));
                case TOO_MANY_SUGGESTIONS -> response.addSuggestions("3").addSuggestions("4");
            }
            observer.onNext(response.build());
            observer.onCompleted();
        }

        public volatile SessionMode sessionMode = SessionMode.LOW;
        public final AtomicInteger scoreCalls = new AtomicInteger();
        /** Highest {@code last_seq} any ScoreSession call carried. */
        public final java.util.concurrent.atomic.AtomicLong lastSeqSeen = new java.util.concurrent.atomic.AtomicLong();
        /** Delay of the SLOW session mode, in milliseconds. */
        public volatile long slowMillis = 1500;

        @Override
        public void scoreSession(ScoreSessionRequest request, StreamObserver<ScoreSessionResponse> observer) {
            scoreCalls.incrementAndGet();
            lastSeqSeen.accumulateAndGet(request.getLastSeq(), Math::max);
            var low = com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_LOW;
            switch (sessionMode) {
                case LOW -> reply(observer, ScoreSessionResponse.newBuilder().setRiskLevel(low).build());
                case MEDIUM -> reply(observer, ScoreSessionResponse.newBuilder()
                        .setRiskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_MEDIUM)
                        .addPressureSignals("field_paste").build());
                case HIGH_WITH_QUESTION -> reply(observer, ScoreSessionResponse.newBuilder()
                        .setRiskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_HIGH)
                        .addPressureSignals("call_active").setInterrupt(true).setFirstQuestion(SESSION_QUESTION).build());
                case SLOW -> {
                    try {
                        TimeUnit.MILLISECONDS.sleep(slowMillis);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    reply(observer, ScoreSessionResponse.newBuilder().setRiskLevel(low).build());
                }
                case UNAVAILABLE -> observer.onError(Status.UNAVAILABLE.withDescription("ai-service down").asRuntimeException());
            }
        }

        private static void reply(StreamObserver<ScoreSessionResponse> observer, ScoreSessionResponse response) {
            observer.onNext(response);
            observer.onCompleted();
        }

        @Override
        public void assess(AssessRequest request, StreamObserver<AssessResponse> observer) {
            assessCalls.incrementAndGet();
            switch (mode) {
                case LOW -> reply(observer, AssessResponse.newBuilder()
                        .setRiskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_LOW).build());
                case MEDIUM_WITH_QUESTION -> reply(observer, AssessResponse.newBuilder()
                        .setRiskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_MEDIUM)
                        .setInterrupt(true).setFirstQuestion(QUESTION).addReasonCodes("NEW_PAYEE").build());
                case SLOW -> {
                    try {
                        TimeUnit.SECONDS.sleep(2);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    reply(observer, AssessResponse.newBuilder()
                            .setRiskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_LOW).build());
                }
                case UNAVAILABLE -> observer.onError(Status.UNAVAILABLE.withDescription("ai-service down").asRuntimeException());
                // RISK_LEVEL_UNSPECIFIED: the adapter must treat it as a malformed answer.
                case INVALID -> reply(observer, AssessResponse.newBuilder().build());
            }
        }

        private static void reply(StreamObserver<AssessResponse> observer, AssessResponse response) {
            observer.onNext(response);
            observer.onCompleted();
        }
    }
}
