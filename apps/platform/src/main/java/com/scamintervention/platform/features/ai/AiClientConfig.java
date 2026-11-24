package com.scamintervention.platform.features.ai;

import com.scamintervention.platform.config.AppProperties;
import io.grpc.ManagedChannel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.grpc.client.GrpcChannelFactory;

/**
 * Wires {@link AiRiskPort} for the api role only; the worker never calls the AI. The channel
 * target comes from {@code spring.grpc.client.channel.ai.target} (env AI_SERVICE_TARGET).
 */
@Configuration(proxyBeanMethods = false)
@Profile("api")
class AiClientConfig {

    static final String CHANNEL = "ai";

    /**
     * Starts connecting at startup instead of on the first call ("kênh gRPC luôn mở sẵn",
     * docs/architecture.md): a cold first call can otherwise spend its whole deadline on the TCP
     * connect. Non-blocking, so the api still starts when ai-service is down.
     */
    @Bean
    ManagedChannel aiChannel(GrpcChannelFactory channels) {
        ManagedChannel channel = channels.createChannel(CHANNEL);
        channel.getState(true);
        return channel;
    }

    @Bean
    AiRiskPort aiRiskPort(ManagedChannel aiChannel, AppProperties properties) {
        return new GrpcAiRiskAdapter(aiChannel, properties.ai());
    }
}
