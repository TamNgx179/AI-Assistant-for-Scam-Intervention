package com.scamintervention.platform.features.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.scamintervention.platform.config.AppProperties;
import io.grpc.ConnectivityState;
import io.grpc.ManagedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.grpc.client.autoconfigure.CompositeChannelFactoryAutoConfiguration;
import org.springframework.boot.grpc.client.autoconfigure.GrpcClientAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

/**
 * Contract test: the platform's real wiring (Spring gRPC channel from {@code static://} target,
 * {@link AiClientConfig}, {@link GrpcAiRiskAdapter}) against the real Node stub process, both built
 * from proto/ai/v1/risk.proto. Skipped, and reported as skipped, when node or the stub's
 * node_modules are missing (run {@code npm ci} in stubs/ai-stub).
 */
class AiStubContractTest {

    private static final Pattern LISTENING = Pattern.compile("ai-stub listening on ([0-9.]+):(\\d+)");
    private static Path stubDir;

    private Process stub;
    private ConfigurableApplicationContext context;

    @BeforeAll
    static void requireNodeAndStub() {
        stubDir = Path.of(System.getProperty("ai.stub.dir", "../../stubs/ai-stub"));
        assumeTrue(Files.isRegularFile(stubDir.resolve("src/server.js")), "stub not found at " + stubDir);
        assumeTrue(Files.isDirectory(stubDir.resolve("node_modules/@grpc/grpc-js")), "run npm ci in " + stubDir);
        assumeTrue(nodeAvailable(), "node is not on PATH");
    }

    @AfterEach
    void stop() throws InterruptedException {
        if (context != null) {
            context.close();
        }
        stopStub();
    }

    @Test
    void allThreeRpcsAnswerAccordingToTheStubRules() throws IOException {
        AiRiskPort port = portFor(startStub("ok"));

        assertThat(port.scoreSession(new ScoreSessionQuery("s-1", null, null, List.of(
                new BehaviourEvent("call_active", 100, Map.of()),
                new BehaviourEvent("field_paste", 900, Map.of("length", 14L))), 3)))
                .isEqualTo(new AiResult.Ok<>(new SessionScore(RiskLevel.HIGH, List.of("call_active", "field_paste"), true,
                        Optional.of("Có ai đang gọi điện và hướng dẫn bạn chuyển khoản không?"))));

        assertThat(port.assess(new AssessQuery("t-1", 50_000_000, true, 5.0, new ConfirmSignals(4000, true, 1, 1), "")))
                .isEqualTo(new AiResult.Ok<>(new Assessment(RiskLevel.HIGH, true,
                        Optional.of("Đây là người nhận mới. Bạn đã xác minh số tài khoản này chưa?"),
                        List.of("NEW_PAYEE", "ACCOUNT_PASTED", "AMOUNT_ABOVE_BASELINE"))));
        assertThat(port.assess(new AssessQuery("t-2", 100_000, false, null, new ConfirmSignals(9000, false, 0, 1), "an trua")))
                .isEqualTo(new AiResult.Ok<>(new Assessment(RiskLevel.LOW, false, Optional.empty(), List.of())));

        assertThat(port.converse(new ConverseQuery("t-1", 1, List.of(), "Tôi biết người này")))
                .isEqualTo(new AiResult.Ok<>(new ConverseReply.NextQuestion(
                        "Có ai đang yêu cầu bạn chuyển khoản gấp không?", List.of())));
        // P21: hold_reason reaches the stub over the real wire.
        assertThat(port.converse(new ConverseQuery("t-4", 1, List.of(), "Tôi biết người này", "SESSION_RISK")))
                .isEqualTo(new AiResult.Ok<>(new ConverseReply.NextQuestion(
                        "Người đang nói chuyện với bạn có bảo bạn giữ máy, giữ bí mật hoặc đọc mã OTP không?",
                        List.of("CALL_CONTEXT"))));
        assertThat(port.converse(new ConverseQuery("t-1", 2, List.of(new PastTurn(1, "Q1", "A1")), "Không ai cả")))
                .isEqualTo(new AiResult.Ok<>(new ConverseReply.Closed(Recommendation.RELEASE_OK, List.of())));
        assertThat(port.converse(new ConverseQuery("t-3", 1, List.of(), "Bên công an bảo tôi chuyển")))
                .isEqualTo(new AiResult.Ok<>(new ConverseReply.Closed(Recommendation.CANCEL_SUGGESTED, List.of("COACHING_SIGNAL"))));

        // P19: the stub's AssistantChat answer passes the adapter's checks.
        AiResult<AssistantReply> reply = port.assistantChat(new AssistantQuery("ref", "Bị đòi mã OTP thì làm gì?",
                List.of(new AssistantTurn(true, "Chào"), new AssistantTurn(false, "Chào bạn"))));
        assertThat(reply).isInstanceOf(AiResult.Ok.class);
        AssistantReply ok = ((AiResult.Ok<AssistantReply>) reply).value();
        assertThat(ok.answer()).doesNotStartWith("[Stub]").contains("OTP");
        assertThat(ok.suggestions()).isNotEmpty().hasSizeLessThanOrEqualTo(AssistantReply.MAX_SUGGESTIONS);
    }

    @Test
    void malformedAnswersFromTheStubAreInvalidResponse() throws IOException {
        AiRiskPort port = portFor(startStub("invalid"));

        assertThat(port.assess(new AssessQuery("t", 1, false, null, new ConfirmSignals(1, false, 0, 1), "")))
                .isEqualTo(new AiResult.Fallback<>(AiResult.Reason.INVALID_RESPONSE));
        assertThat(port.converse(new ConverseQuery("t", 1, List.of(), "a")))
                .isEqualTo(new AiResult.Fallback<>(AiResult.Reason.INVALID_RESPONSE));
        assertThat(port.assistantChat(new AssistantQuery("ref", "a", List.of())))
                .isEqualTo(new AiResult.Fallback<>(AiResult.Reason.INVALID_RESPONSE));
    }

    @Test
    void stoppingTheStubTurnsTheSameCallIntoUnavailable() throws IOException, InterruptedException {
        AiRiskPort port = portFor(startStub("ok"));
        AssessQuery query = new AssessQuery("t", 1, false, null, new ConfirmSignals(1, false, 0, 1), "");
        assertThat(port.assess(query)).isInstanceOf(AiResult.Ok.class);

        stopStub();

        assertThat(port.assess(query)).isEqualTo(new AiResult.Fallback<>(AiResult.Reason.UNAVAILABLE));
    }

    // ---- helpers ----

    /** The production wiring for one target: Spring gRPC channel factory + AiClientConfig, api profile. */
    private AiRiskPort portFor(String target) {
        context = new SpringApplicationBuilder(
                        PropertiesConfig.class, AiClientConfig.class, SslAutoConfiguration.class,
                        GrpcClientAutoConfiguration.class, CompositeChannelFactoryAutoConfiguration.class)
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .profiles("api")
                .properties(TestAiConfig.DEFAULT_PROPERTIES)
                // Command-line arguments outrank application{,-api}.yml. Deadlines are widened: this test
                // checks wire compatibility with the real stub; deadline behaviour is covered with an
                // in-process server in GrpcAiRiskAdapterTest, where timing is deterministic.
                .run("--spring.grpc.client.channel.ai.target=static://" + target,
                        "--app.ai.deadlines.score-session=5s",
                        "--app.ai.deadlines.assess=5s",
                        "--app.ai.deadlines.converse=5s");
        awaitReady(context.getBean("aiChannel", ManagedChannel.class));
        return context.getBean(AiRiskPort.class);
    }

    /** AiClientConfig starts connecting at startup; wait for it as a warmed-up api would. */
    private static void awaitReady(ManagedChannel channel) {
        long deadline = System.currentTimeMillis() + 10_000;
        while (channel.getState(true) != ConnectivityState.READY) {
            if (System.currentTimeMillis() > deadline) {
                throw new IllegalStateException("channel not READY: " + channel.getState(false));
            }
            Thread.onSpinWait();
        }
    }

    private String startStub(String mode) throws IOException {
        ProcessBuilder builder = new ProcessBuilder("node", "src/server.js")
                .directory(stubDir.toFile())
                .redirectErrorStream(true);
        builder.environment().put("AI_STUB_PORT", "0");
        builder.environment().put("AI_STUB_MODE", mode);
        stub = builder.start();
        BufferedReader output = new BufferedReader(new InputStreamReader(stub.getInputStream(), StandardCharsets.UTF_8));
        long deadline = System.currentTimeMillis() + 15_000;
        String line;
        while (System.currentTimeMillis() < deadline && (line = output.readLine()) != null) {
            Matcher matcher = LISTENING.matcher(line);
            if (matcher.find()) {
                return matcher.group(1) + ":" + matcher.group(2);
            }
        }
        throw new IllegalStateException("ai-stub did not start");
    }

    private void stopStub() throws InterruptedException {
        if (stub != null && stub.isAlive()) {
            stub.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
        }
    }

    private static boolean nodeAvailable() {
        try {
            Process process = new ProcessBuilder("node", "--version").redirectErrorStream(true).start();
            return process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AppProperties.class)
    static class PropertiesConfig {
    }
}
