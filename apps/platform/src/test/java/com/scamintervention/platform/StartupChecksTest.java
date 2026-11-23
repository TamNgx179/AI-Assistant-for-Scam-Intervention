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

    private static MockEnvironment environment(String role, String pg, String redis, String rabbit) {
        MockEnvironment environment = new MockEnvironment();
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
