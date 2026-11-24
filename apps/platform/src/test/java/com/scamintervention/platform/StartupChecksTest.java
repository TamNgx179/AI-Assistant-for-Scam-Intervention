package com.scamintervention.platform;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** EC-1 / EC-2 / R-4 at unit level: role first, then every required password. */
class StartupChecksTest {

    @Test
    void passesWithARoleAndAllPasswords() {
        assertThatCode(() -> StartupChecks.check(environment("api", "pg", "redis", "rabbit"))).doesNotThrowAnyException();
    }

    @Test
    void roleIsCheckedBeforePasswords() {
        assertThatThrownBy(() -> StartupChecks.check(environment(null, null, null, null)))
                .hasMessageContaining("Exactly one process role");
    }

    @Test
    void unresolvablePlaceholderIsReportedByItsKey() {
        MockEnvironment environment = environment("worker", null, "redis", "rabbit");
        environment.setProperty("spring.datasource.password", "${POSTGRES_PASSWORD}");

        assertThatThrownBy(() -> StartupChecks.check(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("POSTGRES_PASSWORD (spring.datasource.password)");
    }

    @Test
    void blankPasswordsFromAnUnfilledEnvFileAreRejectedTogether() {
        // .env copied from .env.example without filling in the values
        MockEnvironment environment = environment("api", " ", "", "rabbit");

        assertThatThrownBy(() -> StartupChecks.check(environment))
                .hasMessageContaining("POSTGRES_PASSWORD")
                .hasMessageContaining("REDIS_PASSWORD")
                .message().doesNotContain("RABBITMQ_PASSWORD");
    }

    @Test
    void missingWeakOrNonBase64JwtSecretIsRefusedByName() {
        // EC-10 (P4): HS256 needs a key of at least 256 bits.
        for (String secret : new String[] {"", "   ", "not base64 !!", java.util.Base64.getEncoder().encodeToString(new byte[31])}) {
            MockEnvironment environment = environment("api", "pg", "redis", "rabbit");
            environment.setProperty("app.auth.jwt-secret", secret);
            assertThatThrownBy(() -> StartupChecks.check(environment))
                    .as("secret %s", secret)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("JWT_SECRET");
        }
    }

    @Test
    void thirtyTwoByteJwtSecretIsEnough() {
        MockEnvironment environment = environment("worker", "pg", "redis", "rabbit");
        environment.setProperty("app.auth.jwt-secret", java.util.Base64.getEncoder().encodeToString(new byte[32]));

        assertThatCode(() -> StartupChecks.check(environment)).doesNotThrowAnyException();
    }

    // ---- P4c EC-14 ----

    @Test
    void apiWithoutGoogleWebClientIdDoesNotStart() {
        MockEnvironment environment = environment("api", "pg", "redis", "rabbit");
        environment.setProperty("app.auth.google.web-client-id", "");

        assertThatThrownBy(() -> StartupChecks.check(environment)).hasMessageContaining("GOOGLE_WEB_CLIENT_ID");
    }

    @Test
    void unknownMailProviderDoesNotStart() {
        MockEnvironment environment = environment("api", "pg", "redis", "rabbit");
        environment.setProperty("app.mail.provider", "smtp");

        assertThatThrownBy(() -> StartupChecks.check(environment)).hasMessageContaining("MAIL_PROVIDER");
    }

    @Test
    void brevoNeedsBothApiKeyAndSender() {
        MockEnvironment environment = environment("api", "pg", "redis", "rabbit");
        environment.setProperty("app.mail.provider", "brevo");

        assertThatThrownBy(() -> StartupChecks.check(environment))
                .hasMessageContaining("BREVO_API_KEY")
                .hasMessageContaining("MAIL_FROM");

        environment.setProperty("app.mail.brevo-api-key", "configured");
        environment.setProperty("app.mail.from", "sender@example.com");
        assertThatCode(() -> StartupChecks.check(environment)).doesNotThrowAnyException();
    }

    @Test
    void workerNeedsNeitherGoogleNorMail() {
        MockEnvironment environment = environment("worker", "pg", "redis", "rabbit");
        environment.setProperty("app.auth.google.web-client-id", "");
        environment.setProperty("app.mail.provider", "");

        assertThatCode(() -> StartupChecks.check(environment)).doesNotThrowAnyException();
    }

    private static MockEnvironment environment(String role, String pg, String redis, String rabbit) {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("app.auth.jwt-secret", java.util.Base64.getEncoder().encodeToString(new byte[48]));
        environment.setProperty("app.auth.google.web-client-id", "web.apps.googleusercontent.com");
        environment.setProperty("app.mail.provider", "log");
        if (role != null) {
            environment.setActiveProfiles(role);
        }
        if (pg != null) {
            environment.setProperty("spring.datasource.password", pg);
        }
        if (redis != null) {
            environment.setProperty("spring.data.redis.password", redis);
        }
        if (rabbit != null) {
            environment.setProperty("spring.rabbitmq.password", rabbit);
        }
        return environment;
    }
}
