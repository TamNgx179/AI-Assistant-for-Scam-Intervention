package com.scamintervention.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * EC-2 and R-3. Gradle points PLATFORM_ENV_FILE at a missing file, so the developer's real
 * .env (which does hold POSTGRES_PASSWORD) is not read; if it were, this startup would not
 * fail on the missing password.
 */
class MissingPasswordTest {

    @Test
    void startupFailsAndNamesTheMissingDatabasePassword() {
        assumeTrue(System.getenv("POSTGRES_PASSWORD") == null, "POSTGRES_PASSWORD is set in this shell");
        assertThat(System.getenv("PLATFORM_ENV_FILE")).as("set by the Gradle test task").isNotBlank();

        ThrowingCallable start = () -> {
            try (ConfigurableApplicationContext context = PlatformApplication.application().run(
                    "--spring.profiles.active=worker",
                    "--server.port=0",
                    "--spring.main.banner-mode=off",
                    "--REDIS_PASSWORD=unused",
                    "--RABBITMQ_PASSWORD=unused")) {
                // reaching here means the app started with no database password
            }
        };

        // Fails in StartupChecks, before any connection attempt, naming only what is missing.
        assertThatThrownBy(start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("POSTGRES_PASSWORD")
                .message()
                .doesNotContain("REDIS_PASSWORD")
                .doesNotContain("RABBITMQ_PASSWORD");
    }
}
