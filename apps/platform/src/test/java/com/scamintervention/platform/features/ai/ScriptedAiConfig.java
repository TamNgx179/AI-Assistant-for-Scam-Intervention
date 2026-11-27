package com.scamintervention.platform.features.ai;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.ai.grpc.v1.AssessRequest;
import com.scamintervention.platform.features.ai.grpc.v1.AssessResponse;
import com.scamintervention.platform.features.ai.grpc.v1.RiskServiceGrpc;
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

    /** How the scripted ai-service answers Assess. */
    public enum Mode {
        LOW,
        MEDIUM_WITH_QUESTION,
        SLOW,
        UNAVAILABLE,
        INVALID
    }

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
        return new GrpcAiRiskAdapter(scriptedAiChannel, properties.ai());
    }

    public static final class ScriptedRiskService extends RiskServiceGrpc.RiskServiceImplBase {

        public volatile Mode mode = Mode.LOW;
        public final AtomicInteger assessCalls = new AtomicInteger();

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
