package com.scamintervention.platform.features.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Stream;

import com.scamintervention.platform.features.ai.grpc.v1.AssessRequest;
import com.scamintervention.platform.features.ai.grpc.v1.AssessResponse;
import com.scamintervention.platform.features.ai.grpc.v1.Close;
import com.scamintervention.platform.features.ai.grpc.v1.ConverseRequest;
import com.scamintervention.platform.features.ai.grpc.v1.ConverseResponse;
import com.scamintervention.platform.features.ai.grpc.v1.RiskServiceGrpc;
import com.scamintervention.platform.features.ai.grpc.v1.ScoreSessionRequest;
import com.scamintervention.platform.features.ai.grpc.v1.ScoreSessionResponse;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * The adapter against a real gRPC server (in-process transport): no stub is mocked, so deadlines,
 * status codes and wire encoding behave as in production.
 */
@ExtendWith(OutputCaptureExtension.class)
class GrpcAiRiskAdapterTest {

    private final FakeRiskService service = new FakeRiskService();
    private Server server;
    private ManagedChannel channel;

    /** P29 merge: AnalyzeConversation goes to the chat channel (AI_CHAT_TARGET), every other RPC to the main one. */
    @Test
    void analyzeConversationUsesTheChatChannelAndTheOtherRpcsTheMainOne() throws Exception {
        AtomicInteger mainAnalyze = new AtomicInteger();
        AtomicInteger chatAnalyze = new AtomicInteger();
        AtomicInteger mainAssess = new AtomicInteger();
        AtomicInteger chatAssess = new AtomicInteger();
        String mainName = "main-" + java.util.UUID.randomUUID();
        String chatName = "chat-" + java.util.UUID.randomUUID();
        Server mainServer = InProcessServerBuilder.forName(mainName)
                .addService(new RoutingFake(mainAnalyze, mainAssess, com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_LOW))
                .build().start();
        Server chatServer = InProcessServerBuilder.forName(chatName)
                .addService(new RoutingFake(chatAnalyze, chatAssess, com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_HIGH))
                .build().start();
        ManagedChannel mainChannel = InProcessChannelBuilder.forName(mainName).build();
        ManagedChannel chatChannel = InProcessChannelBuilder.forName(chatName).build();
        try {
            ConversationQuery chat = new ConversationQuery("conv-1", List.of(new ChatLine(false, "Doc ma OTP cho anh", 1)));
            AssessQuery transfer = new AssessQuery("t-1", 100_000, true, null, new ConfirmSignals(20_000L, false, 0, 1), "");
            GrpcAiRiskAdapter split = new GrpcAiRiskAdapter(mainChannel, chatChannel, new TestAiConfig().build());
            AiResult<ConversationRisk> fromChat = split.analyzeConversation(chat);
            assertThat(fromChat).isInstanceOf(AiResult.Ok.class);
            assertThat(((AiResult.Ok<ConversationRisk>) fromChat).value().riskLevel()).isEqualTo(RiskLevel.HIGH);
            assertThat(split.assess(transfer)).isInstanceOf(AiResult.Ok.class);
            assertThat(chatAnalyze.get()).isEqualTo(1);
            assertThat(mainAnalyze.get()).isZero();
            assertThat(mainAssess.get()).isEqualTo(1);
            assertThat(chatAssess.get()).isZero();
            // Without AI_CHAT_TARGET the same channel serves everything (the two-argument constructor).
            GrpcAiRiskAdapter single = new GrpcAiRiskAdapter(mainChannel, new TestAiConfig().build());
            AiResult<ConversationRisk> fromMain = single.analyzeConversation(chat);
            assertThat(((AiResult.Ok<ConversationRisk>) fromMain).value().riskLevel()).isEqualTo(RiskLevel.LOW);
            assertThat(mainAnalyze.get()).isEqualTo(1);
        } finally {
            mainChannel.shutdownNow();
            chatChannel.shutdownNow();
            mainServer.shutdownNow();
            chatServer.shutdownNow();
        }
    }

    /** Answers AnalyzeConversation with a fixed level and Assess LOW, counting the calls. */
    static final class RoutingFake extends RiskServiceGrpc.RiskServiceImplBase {
        private final AtomicInteger analyze;
        private final AtomicInteger assess;
        private final com.scamintervention.platform.features.ai.grpc.v1.RiskLevel level;

        RoutingFake(AtomicInteger analyze, AtomicInteger assess, com.scamintervention.platform.features.ai.grpc.v1.RiskLevel level) {
            this.analyze = analyze;
            this.assess = assess;
            this.level = level;
        }

        @Override
        public void analyzeConversation(com.scamintervention.platform.features.ai.grpc.v1.AnalyzeConversationRequest request,
                StreamObserver<com.scamintervention.platform.features.ai.grpc.v1.AnalyzeConversationResponse> observer) {
            analyze.incrementAndGet();
            observer.onNext(com.scamintervention.platform.features.ai.grpc.v1.AnalyzeConversationResponse.newBuilder()
                    .setRiskLevel(level).build());
            observer.onCompleted();
        }

        @Override
        public void assess(AssessRequest request, StreamObserver<AssessResponse> observer) {
            assess.incrementAndGet();
            observer.onNext(AssessResponse.newBuilder()
                    .setRiskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_LOW).build());
            observer.onCompleted();
        }
    }

    @AfterEach
    void stop() throws InterruptedException {
        service.release.countDown();
        if (channel != null) {
            channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
        if (server != null) {
            server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    // ---- AC-2: valid answers are mapped field by field ----

    @Test
    void scoreSessionMapsRequestAndResponse() {
        service.scoreSession = request -> ScoreSessionResponse.newBuilder()
                .setRiskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_HIGH)
                .addPressureSignals("call_active")
                .setInterrupt(true)
                .setFirstQuestion("Ai đang gọi cho bạn?")
                .build();
        // This test checks field mapping, not the deadline: a generous one keeps a cold first call
        // (class loading, JIT) from turning into a TIMEOUT. Deadlines are tested elsewhere in this class.
        TestAiConfig config = new TestAiConfig();
        config.scoreSession = Duration.ofSeconds(5);
        AiRiskPort port = adapter(config);

        AiResult<SessionScore> result = port.scoreSession(new ScoreSessionQuery("s-1", true, null,
                List.of(new BehaviourEvent("field_paste", 1200, Map.of("length", 12L))), 7));

        assertThat(result).isEqualTo(new AiResult.Ok<>(new SessionScore(
                RiskLevel.HIGH, List.of("call_active"), true, Optional.of("Ai đang gọi cho bạn?"))));
        ScoreSessionRequest sent = service.lastScoreSession.get();
        assertThat(sent.getSessionId()).isEqualTo("s-1");
        assertThat(sent.getLastSeq()).isEqualTo(7);
        assertThat(sent.getUserContext().hasIsNewPayee()).isTrue();
        assertThat(sent.getUserContext().getIsNewPayee()).isTrue();
        assertThat(sent.getUserContext().hasAmountVsBaseline()).as("unknown stays absent").isFalse();
        assertThat(sent.getEvents(0).getType()).isEqualTo("field_paste");
        assertThat(sent.getEvents(0).getAtMs()).isEqualTo(1200);
        assertThat(sent.getEvents(0).getValuesMap()).containsEntry("length", 12L);
    }

    @Test
    void assessMapsRequestAndResponse() {
        service.assess = request -> AssessResponse.newBuilder()
                .setRiskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_LOW)
                .addReasonCodes("KNOWN_PAYEE")
                .build();
        AiRiskPort port = adapter(new TestAiConfig());

        AiResult<Assessment> result = port.assess(new AssessQuery("t-1", 2_500_000, false, 1.5,
                new ConfirmSignals(8000, true, 2, 1), "tien nha"));

        assertThat(result).isEqualTo(new AiResult.Ok<>(
                new Assessment(RiskLevel.LOW, false, Optional.empty(), List.of("KNOWN_PAYEE"))));
        AssessRequest sent = service.lastAssess.get();
        assertThat(sent.getTransferId()).isEqualTo("t-1");
        assertThat(sent.getAmountMinor()).isEqualTo(2_500_000);
        assertThat(sent.getAmountVsBaseline()).isEqualTo(1.5);
        assertThat(sent.getSignals().getAccountPasted()).isTrue();
        assertThat(sent.getSignals().getBackgroundCount()).isEqualTo(2);
        assertThat(sent.getNote()).isEqualTo("tien nha");
    }

    @Test
    void converseMapsNextQuestionAndClose() {
        AiRiskPort port = adapter(new TestAiConfig());
        ConverseQuery query = new ConverseQuery("t-1", 2, List.of(new PastTurn(1, "Q1", "A1")), "A2");

        service.converse = request -> ConverseResponse.newBuilder().setNextQuestion("Q2").addReasonCodes("R").build();
        assertThat(port.converse(query)).isEqualTo(new AiResult.Ok<>(new ConverseReply.NextQuestion("Q2", List.of("R"))));
        assertThat(service.lastConverse.get().getHistory(0).getAnswer()).isEqualTo("A1");
        assertThat(service.lastConverse.get().getTurnSeq()).isEqualTo(2);
        // P21 AC-6: no hold reason known → the field stays empty
        assertThat(service.lastConverse.get().getHoldReason()).isEmpty();
        port.converse(new ConverseQuery("t-1", 2, List.of(), "A2", "SESSION_RISK"));
        assertThat(service.lastConverse.get().getHoldReason()).isEqualTo("SESSION_RISK");

        service.converse = request -> ConverseResponse.newBuilder()
                .setClose(Close.newBuilder().setRecommendation(
                        com.scamintervention.platform.features.ai.grpc.v1.Recommendation.RECOMMENDATION_CANCEL_SUGGESTED))
                .build();
        assertThat(port.converse(query)).isEqualTo(
                new AiResult.Ok<>(new ConverseReply.Closed(Recommendation.CANCEL_SUGGESTED, List.of())));
    }

    // ---- EC-1: deadline ----

    @Test
    void lateAnswerIsATimeoutReturnedAtTheDeadline() {
        TestAiConfig config = new TestAiConfig();
        config.assess = Duration.ofMillis(200);
        service.delayMs = 700;
        service.assess = request -> AssessResponse.newBuilder()
                .setRiskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_LOW).build();
        AiRiskPort port = adapter(config);

        long started = System.nanoTime();
        AiResult<Assessment> result = port.assess(assessQuery("n"));
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertThat(result).isEqualTo(new AiResult.Fallback<>(AiResult.Reason.TIMEOUT));
        assertThat(elapsedMs).isBetween(150L, 600L);
    }

    // ---- EC-2: nothing listening ----

    @Test
    void unreachableServiceIsUnavailableWithoutWaitingForTheDeadline() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", port).usePlaintext().build();
        AiRiskPort adapter = new GrpcAiRiskAdapter(channel, new TestAiConfig().build());

        long started = System.nanoTime();
        AiResult<ConverseReply> result = adapter.converse(new ConverseQuery("t", 1, List.of(), "a"));
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertThat(result).isEqualTo(new AiResult.Fallback<>(AiResult.Reason.UNAVAILABLE));
        assertThat(elapsedMs).as("converse deadline is 4 s").isLessThan(2000);
    }

    // ---- EC-3: circuit breaker per operation ----

    @Test
    void repeatedFailuresOpenTheOperationsBreakerThenHalfOpenRecovers() throws InterruptedException {
        TestAiConfig config = new TestAiConfig();
        config.window = 4;
        config.waitInOpen = Duration.ofMillis(300);
        config.halfOpenCalls = 1;
        service.failWith = Status.INTERNAL;
        GrpcAiRiskAdapter port = adapter(config);

        for (int i = 0; i < 4; i++) {
            assertThat(port.assess(assessQuery("n"))).isEqualTo(new AiResult.Fallback<>(AiResult.Reason.ERROR));
        }
        assertThat(port.breakerState("Assess")).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(port.breakerState("Converse")).as("breakers are per operation").isEqualTo(CircuitBreaker.State.CLOSED);

        int callsBefore = service.calls.get();
        assertThat(port.assess(assessQuery("n"))).isEqualTo(new AiResult.Fallback<>(AiResult.Reason.CIRCUIT_OPEN));
        assertThat(service.calls.get()).as("an open breaker does not send the call").isEqualTo(callsBefore);

        Thread.sleep(400);
        service.failWith = null;
        service.assess = request -> AssessResponse.newBuilder()
                .setRiskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_LOW).build();
        assertThat(port.assess(assessQuery("n"))).isInstanceOf(AiResult.Ok.class);
        assertThat(port.breakerState("Assess")).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    // ---- warm-up: one throwaway call that never counts against the real breakers ----
    @Test
    void warmUpMakesOneCallWithAGenerousDeadlineAndNeverTouchesTheBreakers() {
        TestAiConfig config = new TestAiConfig();
        config.window = 1; // a single failure would open a breaker that counted it
        config.scoreSession = Duration.ofMillis(100);
        service.delayMs = 250; // slower than the production deadline, faster than the warm-up one
        service.failWith = Status.INTERNAL;
        GrpcAiRiskAdapter port = adapter(config);
        port.warmUp();
        assertThat(service.calls.get()).isEqualTo(1);
        assertThat(port.breakerState("ScoreSession")).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(service.lastScoreSession.get().getSessionId()).isEqualTo("warm-up");
        assertThat(service.lastScoreSession.get().getEventsCount()).as("warms the path real jobs use").isEqualTo(1);
    }

    @Test
    void warmUpWithNoAiServiceReturnsQuicklyAndDoesNotThrow() {
        GrpcAiRiskAdapter port = new GrpcAiRiskAdapter(
                io.grpc.inprocess.InProcessChannelBuilder.forName("nobody-listens-" + System.nanoTime()).build(),
                new TestAiConfig().build());
        long started = System.nanoTime();
        port.warmUp();
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(2000);
    }

    @Test
    void slowButSuccessfulCallsAlsoOpenTheBreaker() {
        TestAiConfig config = new TestAiConfig();
        config.window = 4;
        // Wide margins on both sides so a busy machine cannot turn "slow" into "timed out":
        // slow threshold = 50% of 2 s = 1 s, answer after 1.2 s, deadline 2 s.
        config.assess = Duration.ofSeconds(2);
        config.slowPercent = 50;
        service.delayMs = 1200;
        service.assess = request -> AssessResponse.newBuilder()
                .setRiskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_LOW).build();
        GrpcAiRiskAdapter port = adapter(config);

        for (int i = 0; i < 4; i++) {
            assertThat(port.assess(assessQuery("n"))).isInstanceOf(AiResult.Ok.class);
        }

        assertThat(port.breakerState("Assess")).isEqualTo(CircuitBreaker.State.OPEN);
    }

    // ---- EC-4: bulkhead ----

    @Test
    void callsOverTheConcurrencyLimitFailImmediately() throws Exception {
        TestAiConfig config = new TestAiConfig();
        config.bulkhead = 2;
        service.block = true;
        service.converse = request -> ConverseResponse.newBuilder().setNextQuestion("Q").build();
        AiRiskPort port = adapter(config);
        ConverseQuery query = new ConverseQuery("t", 1, List.of(), "a");

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<AiResult<ConverseReply>> first = pool.submit(() -> port.converse(query));
            Future<AiResult<ConverseReply>> second = pool.submit(() -> port.converse(query));
            assertThat(service.inFlight.await(5, TimeUnit.SECONDS)).as("both calls reached the server").isTrue();

            long started = System.nanoTime();
            AiResult<ConverseReply> third = port.converse(query);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

            assertThat(third).isEqualTo(new AiResult.Fallback<>(AiResult.Reason.BULKHEAD_FULL));
            assertThat(elapsedMs).as("no waiting for a permit").isLessThan(200);
            service.release.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).isInstanceOf(AiResult.Ok.class);
            assertThat(second.get(5, TimeUnit.SECONDS)).isInstanceOf(AiResult.Ok.class);
        }
    }

    // ---- EC-5: malformed answers ----

    static Stream<Arguments> malformedAnswers() {
        return Stream.of(
                Arguments.of("score: risk_level UNSPECIFIED", (Function<FakeRiskService, Object>) s -> {
                    s.scoreSession = r -> ScoreSessionResponse.newBuilder().build();
                    return "score";
                }),
                Arguments.of("score: interrupt without first_question", (Function<FakeRiskService, Object>) s -> {
                    s.scoreSession = r -> ScoreSessionResponse.newBuilder()
                            .setRiskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_HIGH)
                            .setInterrupt(true).build();
                    return "score";
                }),
                Arguments.of("assess: unknown risk_level number", (Function<FakeRiskService, Object>) s -> {
                    s.assess = r -> AssessResponse.newBuilder().setRiskLevelValue(99).build();
                    return "assess";
                }),
                Arguments.of("assess: interrupt with blank first_question", (Function<FakeRiskService, Object>) s -> {
                    s.assess = r -> AssessResponse.newBuilder()
                            .setRiskLevel(com.scamintervention.platform.features.ai.grpc.v1.RiskLevel.RISK_LEVEL_HIGH)
                            .setInterrupt(true).setFirstQuestion("  ").build();
                    return "assess";
                }),
                Arguments.of("converse: no outcome", (Function<FakeRiskService, Object>) s -> {
                    s.converse = r -> ConverseResponse.newBuilder().build();
                    return "converse";
                }),
                Arguments.of("converse: blank next_question", (Function<FakeRiskService, Object>) s -> {
                    s.converse = r -> ConverseResponse.newBuilder().setNextQuestion(" ").build();
                    return "converse";
                }),
                Arguments.of("converse: close UNSPECIFIED", (Function<FakeRiskService, Object>) s -> {
                    s.converse = r -> ConverseResponse.newBuilder().setClose(Close.newBuilder()).build();
                    return "converse";
                }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedAnswers")
    void malformedAnswerIsInvalidResponse(String name, Function<FakeRiskService, Object> setup) {
        String operation = (String) setup.apply(service);
        AiRiskPort port = adapter(new TestAiConfig());

        AiResult<?> result = switch (operation) {
            case "score" -> port.scoreSession(new ScoreSessionQuery("s", null, null, List.of(), 1));
            case "assess" -> port.assess(assessQuery("n"));
            default -> port.converse(new ConverseQuery("t", 1, List.of(), "a"));
        };

        assertThat(result).isEqualTo(new AiResult.Fallback<>(AiResult.Reason.INVALID_RESPONSE));
    }

    // ---- EC-6 and R-2 ----

    @Test
    void otherServerErrorIsErrorAndTheLogCarriesNoContent(CapturedOutput output) {
        service.failWith = Status.INTERNAL;
        AiRiskPort port = adapter(new TestAiConfig());

        AiResult<Assessment> result = port.assess(assessQuery("ghi-chu-rieng-tu 0912345678"));

        assertThat(result).isEqualTo(new AiResult.Fallback<>(AiResult.Reason.ERROR));
        assertThat(output).contains("AI Assess fell back: ERROR (INTERNAL)")
                .doesNotContain("ghi-chu-rieng-tu")
                .doesNotContain("0912345678");
    }

    // ---- helpers ----

    private GrpcAiRiskAdapter adapter(TestAiConfig config) {
        String name = InProcessServerBuilder.generateName();
        try {
            server = InProcessServerBuilder.forName(name).addService(service).build().start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        channel = InProcessChannelBuilder.forName(name).build();
        return new GrpcAiRiskAdapter(channel, config.build());
    }

    private static AssessQuery assessQuery(String note) {
        return new AssessQuery("t-1", 100_000, true, null, new ConfirmSignals(1000, false, 0, 1), note);
    }

    /** Real gRPC service implementation whose behaviour each test sets. */
    static final class FakeRiskService extends RiskServiceGrpc.RiskServiceImplBase {
        volatile Function<ScoreSessionRequest, ScoreSessionResponse> scoreSession;
        volatile Function<AssessRequest, AssessResponse> assess;
        volatile Function<ConverseRequest, ConverseResponse> converse;
        volatile Status failWith;
        volatile long delayMs;
        volatile boolean block;
        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch inFlight = new CountDownLatch(2);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicReference<ScoreSessionRequest> lastScoreSession = new AtomicReference<>();
        final AtomicReference<AssessRequest> lastAssess = new AtomicReference<>();
        final AtomicReference<ConverseRequest> lastConverse = new AtomicReference<>();

        @Override
        public void scoreSession(ScoreSessionRequest request, StreamObserver<ScoreSessionResponse> observer) {
            lastScoreSession.set(request);
            answer(observer, () -> scoreSession.apply(request));
        }

        @Override
        public void assess(AssessRequest request, StreamObserver<AssessResponse> observer) {
            lastAssess.set(request);
            answer(observer, () -> assess.apply(request));
        }

        @Override
        public void converse(ConverseRequest request, StreamObserver<ConverseResponse> observer) {
            lastConverse.set(request);
            answer(observer, () -> converse.apply(request));
        }

        private <T> void answer(StreamObserver<T> observer, java.util.function.Supplier<T> response) {
            calls.incrementAndGet();
            try {
                if (block) {
                    inFlight.countDown();
                    release.await(10, TimeUnit.SECONDS);
                }
                if (delayMs > 0) {
                    Thread.sleep(delayMs);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (failWith != null) {
                observer.onError(failWith.asRuntimeException());
                return;
            }
            observer.onNext(response.get());
            observer.onCompleted();
        }
    }
}
