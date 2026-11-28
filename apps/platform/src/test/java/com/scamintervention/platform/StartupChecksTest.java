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

    // ---- P6 EC-12 ----

    @Test
    void workerWithFcmNeedsTheProjectAndAReadableServiceAccountFile(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws java.io.IOException {
        MockEnvironment environment = environment("worker", "pg", "redis", "rabbit");
        environment.setProperty("app.push.provider", "fcm");
        assertThatThrownBy(() -> StartupChecks.check(environment))
                .hasMessageContaining("FIREBASE_PROJECT_ID")
                .hasMessageContaining("FIREBASE_SERVICE_ACCOUNT_FILE");

        environment.setProperty("app.push.firebase-project-id", "fraud-detection-test");
        environment.setProperty("app.push.service-account-file", dir.resolve("missing.json").toString());
        assertThatThrownBy(() -> StartupChecks.check(environment))
                .hasMessageContaining("FIREBASE_SERVICE_ACCOUNT_FILE (app.push.service-account-file: no readable file")
                .message().doesNotContain("FIREBASE_PROJECT_ID");

        java.nio.file.Path key = java.nio.file.Files.writeString(dir.resolve("key.json"), "{}");
        environment.setProperty("app.push.service-account-file", key.toString());
        assertThatCode(() -> StartupChecks.check(environment)).doesNotThrowAnyException();
    }

    @Test
    void workerWithAnUnknownPushProviderDoesNotStartButTheApiDoesNotCare() {
        MockEnvironment worker = environment("worker", "pg", "redis", "rabbit");
        worker.setProperty("app.push.provider", "apns");
        assertThatThrownBy(() -> StartupChecks.check(worker)).hasMessageContaining("PUSH_PROVIDER");

        MockEnvironment api = environment("api", "pg", "redis", "rabbit");
        api.setProperty("app.push.provider", "fcm");
        assertThatCode(() -> StartupChecks.check(api)).as("FCM credentials live on the worker only").doesNotThrowAnyException();
    }

    private static MockEnvironment environment(String role, String pg, String redis, String rabbit) {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("app.auth.jwt-secret", java.util.Base64.getEncoder().encodeToString(new byte[48]));
        environment.setProperty("app.auth.google.web-client-id", "web.apps.googleusercontent.com");
        environment.setProperty("app.mail.provider", "log");
        environment.setProperty("app.push.provider", "log");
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
