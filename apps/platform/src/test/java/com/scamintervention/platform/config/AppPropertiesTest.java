package com.scamintervention.platform.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** EC-7: app.ai binds from the real application.yml, and a value that weakens a safeguard stops startup. */
class AppPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer()) // loads src/main/resources/application.yml
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void applicationYmlDefaultsBindAndPassValidation() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            AppProperties.Ai ai = context.getBean(AppProperties.class).ai();
            assertThat(ai.deadlines().scoreSession()).isEqualTo(Duration.ofMillis(300));
            assertThat(ai.deadlines().assess()).isEqualTo(Duration.ofMillis(800));
            assertThat(ai.deadlines().converse()).isEqualTo(Duration.ofSeconds(4));
            // P29: ai-service may ask DeepSeek (8 s, one retry, 11 s in all).
            assertThat(ai.deadlines().assistant()).isEqualTo(Duration.ofSeconds(12));
            AppProperties.RiskScore risk = context.getBean(AppProperties.class).riskScore();
            assertThat(risk.intercept()).isEqualTo(-3.0);
            assertThat(risk.warnAt()).isEqualTo(0.30);
            assertThat(risk.highAt()).isEqualTo(0.70);
            assertThat(risk.precheckTtl()).isEqualTo(Duration.ofMinutes(15));
            assertThat(risk.caps().call()).isEqualTo(2.0);
            assertThat(risk.weights().drainsBalance()).isEqualTo(1.3);
            assertThat(risk.triggers().rapidWindow()).isEqualTo(Duration.ofMinutes(30));
            assertThat(ai.circuitBreaker().slidingWindowSize()).isEqualTo(20);
            assertThat(ai.circuitBreaker().failureRateThreshold()).isEqualTo(50);
            assertThat(ai.circuitBreaker().slowCallRateThreshold()).isEqualTo(80);
            assertThat(ai.circuitBreaker().waitInOpenState()).isEqualTo(Duration.ofSeconds(30));
            assertThat(ai.circuitBreaker().permittedCallsInHalfOpenState()).isEqualTo(3);
            assertThat(ai.bulkhead().maxConcurrentCalls()).isEqualTo(20);
            assertThat(ai.bulkhead().assistantConcurrentCalls()).isEqualTo(10);
        });
    }

    @ParameterizedTest
    @CsvSource({
        "app.ai.deadlines.assess=0ms, ai.deadlines.assess",
        "app.ai.deadlines.converse=-1s, ai.deadlines.converse",
        "app.ai.circuit-breaker.failure-rate-threshold=101, ai.circuitBreaker.failureRateThreshold",
        "app.ai.circuit-breaker.slow-call-percent-of-deadline=0, ai.circuitBreaker.slowCallPercentOfDeadline",
        "app.ai.bulkhead.max-concurrent-calls=0, ai.bulkhead.maxConcurrentCalls"
    })
    void invalidValueStopsStartupNamingTheProperty(String override, String fieldPath) {
        runner.withPropertyValues(override).run(context -> {
            assertThat(context).hasFailed();
            // Spring reports e.g. "Field error in object 'app' on field 'ai.circuitBreaker.failureRateThreshold'"
            assertThat(context.getStartupFailure()).hasStackTraceContaining("on field '" + fieldPath + "'");
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AppProperties.class)
    static class PropertiesConfig {
    }
}
