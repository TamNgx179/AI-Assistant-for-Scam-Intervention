package com.scamintervention.platform;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Fails startup before any bean is created when the process role is missing or ambiguous, or
 * a required password is missing or blank, the JWT secret is weak, or (api role) Google or mail
 * settings are missing.
 *
 * <p>Spring's property binding leaves an unresolvable {@code ${POSTGRES_PASSWORD}} as literal
 * text, so without this check the app would try to log in with that text and fail later with an
 * unrelated driver error.
 */
final class StartupChecks implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {

    /** Spring property -> the .env / environment key that normally supplies it. */
    static final Map<String, String> REQUIRED_SECRETS = new LinkedHashMap<>();

    static {
        REQUIRED_SECRETS.put("spring.datasource.password", "POSTGRES_PASSWORD");
        REQUIRED_SECRETS.put("spring.data.redis.password", "REDIS_PASSWORD");
        REQUIRED_SECRETS.put("spring.rabbitmq.password", "RABBITMQ_PASSWORD");
    }

    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        check(event.getEnvironment());
    }

    static void check(ConfigurableEnvironment environment) {
        ProcessRole role = ProcessRole.from(environment);
        List<String> missing = new ArrayList<>();
        REQUIRED_SECRETS.forEach((property, key) -> {
            if (isBlank(environment, property)) {
                missing.add(key + " (" + property + ")");
            }
        });
        if (!strongJwtSecret(environment)) {
            missing.add("JWT_SECRET (app.auth.jwt-secret, base64 of at least " + MIN_JWT_SECRET_BYTES + " random bytes)");
        }
        if (role == ProcessRole.API) {
            if (isBlank(environment, "app.auth.google.web-client-id")) {
                missing.add("GOOGLE_WEB_CLIENT_ID (app.auth.google.web-client-id, the Web OAuth client id)");
            }
            String provider = isBlank(environment, "app.mail.provider") ? "" : environment.getProperty("app.mail.provider").trim();
            if (!provider.equals("log") && !provider.equals("brevo")) {
                missing.add("MAIL_PROVIDER (app.mail.provider must be log or brevo)");
            }
            if (provider.equals("brevo")) {
                if (isBlank(environment, "app.mail.brevo-api-key")) {
                    missing.add("BREVO_API_KEY (app.mail.brevo-api-key)");
                }
                if (isBlank(environment, "app.mail.from")) {
                    missing.add("MAIL_FROM (app.mail.from, a sender address verified in Brevo)");
                }
            }
        }
        if (role == ProcessRole.WORKER) {
            checkPush(environment, missing);
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Missing required settings: " + String.join(", ", missing)
                    + ". Set them in the repo-root .env (see .env.example), PLATFORM_ENV_FILE, or the environment.");
        }
    }

    /** Worker: PUSH_PROVIDER is log or fcm; fcm needs the project id and a readable service account file. */
    private static void checkPush(ConfigurableEnvironment environment, List<String> missing) {
        String provider = isBlank(environment, "app.push.provider") ? "" : environment.getProperty("app.push.provider").trim();
        if (!provider.equals("log") && !provider.equals("fcm")) {
            missing.add("PUSH_PROVIDER (app.push.provider must be log or fcm)");
            return;
        }
        if (!provider.equals("fcm")) {
            return;
        }
        if (isBlank(environment, "app.push.firebase-project-id")) {
            missing.add("FIREBASE_PROJECT_ID (app.push.firebase-project-id)");
        }
        if (isBlank(environment, "app.push.service-account-file")) {
            missing.add("FIREBASE_SERVICE_ACCOUNT_FILE (app.push.service-account-file)");
        } else {
            java.nio.file.Path file = java.nio.file.Path.of(environment.getProperty("app.push.service-account-file").trim());
            if (!java.nio.file.Files.isRegularFile(file) || !java.nio.file.Files.isReadable(file)) {
                missing.add("FIREBASE_SERVICE_ACCOUNT_FILE (app.push.service-account-file: no readable file at that path)");
            }
        }
    }

    static final int MIN_JWT_SECRET_BYTES = 32;

    /** The HS256 key must be base64 and decode to at least 32 bytes (256 bits). */
    private static boolean strongJwtSecret(ConfigurableEnvironment environment) {
        if (isBlank(environment, "app.auth.jwt-secret")) {
            return false;
        }
        try {
            return Base64.getDecoder().decode(environment.getProperty("app.auth.jwt-secret").trim()).length
                    >= MIN_JWT_SECRET_BYTES;
        } catch (IllegalArgumentException notBase64) {
            return false;
        }
    }

    private static boolean isBlank(ConfigurableEnvironment environment, String property) {
        try {
            String value = environment.getProperty(property);
            return value == null || value.isBlank();
        } catch (IllegalArgumentException unresolvablePlaceholder) {
            return true;
        }
    }
}
