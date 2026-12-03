package com.scamintervention.platform.features.ai;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.ai.grpc.v1.AnalyzeConversationRequest;
import com.scamintervention.platform.features.ai.grpc.v1.AnalyzeConversationResponse;
import com.scamintervention.platform.features.ai.grpc.v1.ChatRole;
import com.scamintervention.platform.features.ai.grpc.v1.AssessRequest;
import com.scamintervention.platform.features.ai.grpc.v1.AssessResponse;
import com.scamintervention.platform.features.ai.grpc.v1.ConverseRequest;
import com.scamintervention.platform.features.ai.grpc.v1.ConverseResponse;
import com.scamintervention.platform.features.ai.grpc.v1.DialogueTurn;
import com.scamintervention.platform.features.ai.grpc.v1.RiskServiceGrpc;
import com.scamintervention.platform.features.ai.grpc.v1.ScoreSessionRequest;
import com.scamintervention.platform.features.ai.grpc.v1.ScoreSessionResponse;
import com.scamintervention.platform.features.ai.grpc.v1.SessionEvent;
import com.scamintervention.platform.features.ai.grpc.v1.TransferSignals;
import com.scamintervention.platform.features.ai.grpc.v1.UserContext;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.grpc.Channel;
import io.grpc.StatusRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link AiRiskPort} over gRPC. Each call goes: shared bulkhead (no waiting) -> the operation's
 * circuit breaker -> blocking stub with a per-call deadline -> response validation. Every
 * failure becomes an {@link AiResult.Fallback}; nothing is thrown to the caller, and no gRPC
 * or protobuf type leaves this package.
 */
final class GrpcAiRiskAdapter implements AiRiskPort {

    private static final Logger log = LoggerFactory.getLogger(GrpcAiRiskAdapter.class);

    private final RiskServiceGrpc.RiskServiceBlockingStub stub;
    /** AnalyzeConversation only (P29 merge: the team's chat-detection service); the same channel unless split. */
    private final RiskServiceGrpc.RiskServiceBlockingStub chatStub;
    private final AppProperties.Ai config;
    private final AppProperties.Deadlines deadlines;
    private final Bulkhead bulkhead;
    private final CircuitBreaker scoreSessionBreaker;
    private final CircuitBreaker assessBreaker;
    private final CircuitBreaker converseBreaker;
    private final CircuitBreaker analyzeBreaker;
    private final Bulkhead assistantBulkhead;
    private final CircuitBreaker assistantBreaker;

    GrpcAiRiskAdapter(Channel channel, AppProperties.Ai config) {
        this(channel, channel, config);
    }

    /** {@code chatChannel} serves AnalyzeConversation, {@code channel} every other RPC. */
    GrpcAiRiskAdapter(Channel channel, Channel chatChannel, AppProperties.Ai config) {
        this.stub = RiskServiceGrpc.newBlockingStub(channel);
        this.chatStub = RiskServiceGrpc.newBlockingStub(chatChannel);
        this.config = config;
        this.deadlines = config.deadlines();
        this.bulkhead = Bulkhead.of("ai", BulkheadConfig.custom()
                .maxConcurrentCalls(config.bulkhead().maxConcurrentCalls())
                .maxWaitDuration(Duration.ZERO)
                .build());
        this.scoreSessionBreaker = breaker("ai-score-session", config.circuitBreaker(), deadlines.scoreSession());
        this.assessBreaker = breaker("ai-assess", config.circuitBreaker(), deadlines.assess());
        this.converseBreaker = breaker("ai-converse", config.circuitBreaker(), deadlines.converse());
        this.analyzeBreaker = breaker("ai-analyze-conversation", config.circuitBreaker(), ANALYZE_DEADLINE);
        // Own bulkhead: up to 8 s per call must never take the slots transfer decisions need.
        this.assistantBulkhead = Bulkhead.of("ai-assistant", BulkheadConfig.custom()
                .maxConcurrentCalls(config.bulkhead().assistantConcurrentCalls())
                .maxWaitDuration(Duration.ZERO)
                .build());
        this.assistantBreaker = breaker("ai-assistant-chat", config.circuitBreaker(), deadlines.assistant());
    }

    @Override
    public AiResult<SessionScore> scoreSession(ScoreSessionQuery query) {
        return call("ScoreSession", scoreSessionBreaker, () -> toSessionScore(
                stub.withDeadlineAfter(deadlines.scoreSession().toMillis(), TimeUnit.MILLISECONDS)
                        .scoreSession(toProto(query))));
    }

    @Override
    public AiResult<Assessment> assess(AssessQuery query) {
        return call("Assess", assessBreaker, () -> toAssessment(
                stub.withDeadlineAfter(deadlines.assess().toMillis(), TimeUnit.MILLISECONDS)
                        .assess(toProto(query))));
    }

    @Override
    public AiResult<ConverseReply> converse(ConverseQuery query) {
        return call("Converse", converseBreaker, () -> toConverseReply(
                stub.withDeadlineAfter(deadlines.converse().toMillis(), TimeUnit.MILLISECONDS)
                        .converse(toProto(query))));
    }

    /** AnalyzeConversation runs in the background (P18), so it gets a fixed, generous deadline. */
    static final Duration ANALYZE_DEADLINE = Duration.ofSeconds(3);

    @Override
    public AiResult<ConversationRisk> analyzeConversation(ConversationQuery query) {
        return call("AnalyzeConversation", analyzeBreaker, () -> toConversationRisk(
                chatStub.withDeadlineAfter(ANALYZE_DEADLINE.toMillis(), TimeUnit.MILLISECONDS)
                        .analyzeConversation(toProto(query))));
    }

    @Override
    public AiResult<AssistantReply> assistantChat(AssistantQuery query) {
        return call("AssistantChat", assistantBulkhead, assistantBreaker, () -> toAssistantReply(
                stub.withDeadlineAfter(deadlines.assistant().toMillis(), TimeUnit.MILLISECONDS)
                        .assistantChat(toProto(query))));
    }

    /** Warm-up deadline: longer than any production deadline, because a user is not waiting for it. */
    static final Duration WARM_UP_DEADLINE = Duration.ofSeconds(3);

    @Override
    public void warmUp() {
        try {
            AppProperties.Deadlines d = config.deadlines();
            // Same channel, own breakers and bulkhead: a failed warm-up can never open the real ones.
            GrpcAiRiskAdapter warm = new GrpcAiRiskAdapter(stub.getChannel(), new AppProperties.Ai(
                    new AppProperties.Deadlines(WARM_UP_DEADLINE, d.assess(), d.converse(), d.assistant()), config.circuitBreaker(), config.bulkhead()));
            long start = System.nanoTime();
            AiResult<SessionScore> result = warm.scoreSession(new ScoreSessionQuery("warm-up", false, 1.0,
                    List.of(new BehaviourEvent("screen_view", 0, java.util.Map.of("warm_up", 1L))), 0));
            log.info("ai_warm_up result={} elapsedMs={}", result instanceof AiResult.Ok ? "ok" : "fallback",
                    (System.nanoTime() - start) / 1_000_000);
        } catch (RuntimeException e) {
            log.warn("ai_warm_up failed error={}", e.getClass().getSimpleName());
        }
    }

    CircuitBreaker.State breakerState(String operation) {
        return switch (operation) {
            case "ScoreSession" -> scoreSessionBreaker.getState();
            case "Assess" -> assessBreaker.getState();
            case "Converse" -> converseBreaker.getState();
            case "AnalyzeConversation" -> analyzeBreaker.getState();
            case "AssistantChat" -> assistantBreaker.getState();
            default -> throw new IllegalArgumentException(operation);
        };
    }

    private <T> AiResult<T> call(String operation, CircuitBreaker breaker, Supplier<T> rpc) {
        return call(operation, bulkhead, breaker, rpc);
    }

    private <T> AiResult<T> call(String operation, Bulkhead limit, CircuitBreaker breaker, Supplier<T> rpc) {
        Supplier<T> guarded = Bulkhead.decorateSupplier(limit, CircuitBreaker.decorateSupplier(breaker, rpc));
        try {
            return new AiResult.Ok<>(guarded.get());
        } catch (BulkheadFullException e) {
            return fallback(operation, AiResult.Reason.BULKHEAD_FULL, null);
        } catch (CallNotPermittedException e) {
            return fallback(operation, AiResult.Reason.CIRCUIT_OPEN, null);
        } catch (StatusRuntimeException e) {
            AiResult.Reason reason = switch (e.getStatus().getCode()) {
                case DEADLINE_EXCEEDED -> AiResult.Reason.TIMEOUT;
                case UNAVAILABLE -> AiResult.Reason.UNAVAILABLE;
                default -> AiResult.Reason.ERROR;
            };
            return fallback(operation, reason, e.getStatus().getCode().name());
        } catch (InvalidAiResponseException e) {
            return fallback(operation, AiResult.Reason.INVALID_RESPONSE, e.getMessage());
        } catch (RuntimeException e) {
            return fallback(operation, AiResult.Reason.ERROR, e.getClass().getSimpleName());
        }
    }

    private static <T> AiResult<T> fallback(String operation, AiResult.Reason reason, String detail) {
        // Never log request or response content: answers and notes are personal data.
        log.warn("AI {} fell back: {}{}", operation, reason, detail == null ? "" : " (" + detail + ")");
        return new AiResult.Fallback<>(reason);
    }

    private static CircuitBreaker breaker(String name, AppProperties.CircuitBreaker config, Duration deadline) {
        Duration slow = deadline.multipliedBy(config.slowCallPercentOfDeadline()).dividedBy(100);
        return CircuitBreaker.of(name, CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(config.slidingWindowSize())
                .minimumNumberOfCalls(config.slidingWindowSize())
                .failureRateThreshold(config.failureRateThreshold())
                .slowCallRateThreshold(config.slowCallRateThreshold())
                .slowCallDurationThreshold(slow.isZero() ? Duration.ofMillis(1) : slow)
                .waitDurationInOpenState(config.waitInOpenState())
                .permittedNumberOfCallsInHalfOpenState(config.permittedCallsInHalfOpenState())
                .build());
    }

    // ---- domain -> protobuf ----

    private static ScoreSessionRequest toProto(ScoreSessionQuery query) {
        UserContext.Builder context = UserContext.newBuilder();
        if (query.isNewPayee() != null) {
            context.setIsNewPayee(query.isNewPayee());
        }
        if (query.amountVsBaseline() != null) {
            context.setAmountVsBaseline(query.amountVsBaseline());
        }
        ScoreSessionRequest.Builder request = ScoreSessionRequest.newBuilder()
                .setSessionId(query.sessionId())
                .setUserContext(context)
                .setLastSeq(query.lastSeq());
        for (BehaviourEvent event : query.events()) {
            request.addEvents(SessionEvent.newBuilder()
                    .setType(event.type())
                    .setAtMs(event.atMs())
                    .putAllValues(event.values()));
        }
        return request.build();
    }

    private static AssessRequest toProto(AssessQuery query) {
        ConfirmSignals signals = query.signals();
        AssessRequest.Builder request = AssessRequest.newBuilder()
                .setTransferId(query.transferId())
                .setAmountMinor(query.amountMinor())
                .setIsNewPayee(query.isNewPayee())
                .setSignals(TransferSignals.newBuilder()
                        .setTimeToConfirmMs(signals.timeToConfirmMs())
                        .setAccountPasted(signals.accountPasted())
                        .setBackgroundCount(signals.backgroundCount())
                        .setConfirmTapCount(signals.confirmTapCount()))
                .setNote(query.note() == null ? "" : query.note());
        if (query.amountVsBaseline() != null) {
            request.setAmountVsBaseline(query.amountVsBaseline());
        }
        return request.build();
    }

    private static ConverseRequest toProto(ConverseQuery query) {
        ConverseRequest.Builder request = ConverseRequest.newBuilder()
                .setTransferId(query.transferId())
                .setTurnSeq(query.turnSeq())
                .setAnswer(query.answer());
        if (query.holdReason() != null) request.setHoldReason(query.holdReason());
        for (PastTurn turn : query.history()) {
            request.addHistory(DialogueTurn.newBuilder()
                    .setTurnSeq(turn.turnSeq())
                    .setQuestion(turn.question())
                    .setAnswer(turn.answer()));
        }
        return request.build();
    }

    // ---- protobuf -> domain, rejecting anything the platform cannot act on ----

    private static AnalyzeConversationRequest toProto(ConversationQuery query) {
        AnalyzeConversationRequest.Builder request = AnalyzeConversationRequest.newBuilder()
                .setConversationRef(query.conversationRef());
        for (ChatLine line : query.lines()) {
            request.addLines(com.scamintervention.platform.features.ai.grpc.v1.ChatLine.newBuilder()
                    .setRole(line.fromProtectedMember() ? ChatRole.CHAT_ROLE_SELF : ChatRole.CHAT_ROLE_OTHER)
                    .setText(line.text())
                    .setAtMs(line.atMs()));
        }
        return request.build();
    }

    private static com.scamintervention.platform.features.ai.grpc.v1.AssistantChatRequest toProto(AssistantQuery query) {
        var request = com.scamintervention.platform.features.ai.grpc.v1.AssistantChatRequest.newBuilder()
                .setUserRef(query.userRef())
                .setMessage(query.message())
                .setLocale("vi")
                .addAllContextCodes(query.contextCodes())
                .setPrecheckRef(query.precheckRef())
                .setOpening(query.opening())
                .setCheckMode(query.checkMode())
                .addAllAskedIds(query.askedIds())
                .setChoice(query.choice());
        for (AssistantTurn turn : query.history()) {
            request.addHistory(com.scamintervention.platform.features.ai.grpc.v1.AssistantTurn.newBuilder()
                    .setRole(turn.fromUser()
                            ? com.scamintervention.platform.features.ai.grpc.v1.AssistantRole.ASSISTANT_ROLE_USER
                            : com.scamintervention.platform.features.ai.grpc.v1.AssistantRole.ASSISTANT_ROLE_ASSISTANT)
                    .setText(turn.text()));
        }
        return request.build();
    }

    /** Anything the app could not show as is counts as invalid, so the platform answers instead. */
    static AssistantReply toAssistantReply(com.scamintervention.platform.features.ai.grpc.v1.AssistantChatResponse response) {
        String answer = response.getAnswer().strip();
        // P29 addendum: a check step may have no bridge text, so only the question then.
        String question = response.getQuestion().strip();
        String questionId = response.getQuestionId().strip();
        String redFlag = response.getQuestionRedFlag().strip();
        String classified = response.getClassified().strip();
        if (answer.length() > AssistantReply.MAX_ANSWER || (answer.isEmpty() && question.isEmpty() && classified.isEmpty())) {
            throw new InvalidAiResponseException("answer length " + answer.length());
        }
        if (!question.isEmpty() && (question.length() > AssistantReply.MAX_QUESTION || questionId.isEmpty()
                || questionId.length() > 40 || !(redFlag.equals("YES") || redFlag.equals("NO")))) {
            throw new InvalidAiResponseException("check question");
        }
        if (!classified.isEmpty() && !java.util.Set.of("YES", "NO", "UNSURE").contains(classified)) {
            throw new InvalidAiResponseException("classified " + classified);
        }
        if (response.getSuggestionsCount() > AssistantReply.MAX_SUGGESTIONS) {
            throw new InvalidAiResponseException("suggestions " + response.getSuggestionsCount());
        }
        List<String> suggestions = new java.util.ArrayList<>();
        for (String suggestion : response.getSuggestionsList()) {
            String text = suggestion.strip();
            if (text.isEmpty() || text.length() > AssistantReply.MAX_SUGGESTION) {
                throw new InvalidAiResponseException("suggestion length " + text.length());
            }
            suggestions.add(text);
        }
        return new AssistantReply(answer, suggestions, response.getSource().strip(), question.isEmpty() ? "" : questionId, question,
                question.isEmpty() ? "" : redFlag, classified);
    }

    private static ConversationRisk toConversationRisk(AnalyzeConversationResponse response) {
        return new ConversationRisk(riskLevel(response.getRiskLevel()), response.getReasonCodesList());
    }

    private static SessionScore toSessionScore(ScoreSessionResponse response) {
        RiskLevel level = riskLevel(response.getRiskLevel());
        Optional<String> question = question(response.hasFirstQuestion(), response.getFirstQuestion());
        requireQuestionWhenInterrupting(response.getInterrupt(), question);
        return new SessionScore(level, response.getPressureSignalsList(), response.getInterrupt(), question);
    }

    private static Assessment toAssessment(AssessResponse response) {
        RiskLevel level = riskLevel(response.getRiskLevel());
        Optional<String> question = question(response.hasFirstQuestion(), response.getFirstQuestion());
        requireQuestionWhenInterrupting(response.getInterrupt(), question);
        return new Assessment(level, response.getInterrupt(), question, response.getReasonCodesList());
    }

    private static ConverseReply toConverseReply(ConverseResponse response) {
        List<String> reasons = response.getReasonCodesList();
        return switch (response.getOutcomeCase()) {
            case NEXT_QUESTION -> {
                if (response.getNextQuestion().isBlank()) {
                    throw new InvalidAiResponseException("next_question is blank");
                }
                yield new ConverseReply.NextQuestion(response.getNextQuestion(), reasons);
            }
            case CLOSE -> new ConverseReply.Closed(recommendation(response.getClose().getRecommendation()), reasons);
            case OUTCOME_NOT_SET -> throw new InvalidAiResponseException("outcome not set");
        };
    }

    private static RiskLevel riskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel level) {
        return switch (level) {
            case RISK_LEVEL_LOW -> RiskLevel.LOW;
            case RISK_LEVEL_MEDIUM -> RiskLevel.MEDIUM;
            case RISK_LEVEL_HIGH -> RiskLevel.HIGH;
            case RISK_LEVEL_UNSPECIFIED, UNRECOGNIZED -> throw new InvalidAiResponseException("risk_level " + level);
        };
    }

    private static Recommendation recommendation(
            com.scamintervention.platform.features.ai.grpc.v1.Recommendation recommendation) {
        return switch (recommendation) {
            case RECOMMENDATION_RELEASE_OK -> Recommendation.RELEASE_OK;
            case RECOMMENDATION_CANCEL_SUGGESTED -> Recommendation.CANCEL_SUGGESTED;
            case RECOMMENDATION_UNSURE -> Recommendation.UNSURE;
            case RECOMMENDATION_UNSPECIFIED, UNRECOGNIZED ->
                    throw new InvalidAiResponseException("recommendation " + recommendation);
        };
    }

    private static Optional<String> question(boolean present, String text) {
        return present && !text.isBlank() ? Optional.of(text) : Optional.empty();
    }

    private static void requireQuestionWhenInterrupting(boolean interrupt, Optional<String> question) {
        if (interrupt && question.isEmpty()) {
            throw new InvalidAiResponseException("interrupt without first_question");
        }
    }

    /** The answer cannot be acted on; counted as a failure by the circuit breaker. */
    static final class InvalidAiResponseException extends RuntimeException {
        InvalidAiResponseException(String message) {
            super(message, null, false, false);
        }
    }
}
