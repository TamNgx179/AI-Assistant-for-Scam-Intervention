package com.scamintervention.platform;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Fails startup before any bean is created when the process role is missing or ambiguous, or
 * a required password is missing or blank.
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
        ProcessRole.from(environment);
        List<String> missing = new ArrayList<>();
        REQUIRED_SECRETS.forEach((property, key) -> {
            if (isBlank(environment, property)) {
                missing.add(key + " (" + property + ")");
            }
        });
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Missing required settings: " + String.join(", ", missing)
                    + ". Set them in the repo-root .env (see .env.example), PLATFORM_ENV_FILE, or the environment.");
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
