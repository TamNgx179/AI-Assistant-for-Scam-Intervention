package com.scamintervention.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** EC-1: exactly one role profile, or the process refuses to start. */
class ProcessRoleTest {

    @Test
    void resolvesEachSingleRole() {
        assertThat(ProcessRole.from(withProfiles("api"))).isEqualTo(ProcessRole.API);
        assertThat(ProcessRole.from(withProfiles("worker"))).isEqualTo(ProcessRole.WORKER);
        assertThat(ProcessRole.from(withProfiles("worker", "local"))).isEqualTo(ProcessRole.WORKER);
    }

    @Test
    void refusesNoRoleProfile() {
        assertThatThrownBy(() -> ProcessRole.from(withProfiles("local")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'api'")
                .hasMessageContaining("'worker'");
    }

    @Test
    void refusesBothRoleProfiles() {
        assertThatThrownBy(() -> ProcessRole.from(withProfiles("api", "worker")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Exactly one process role");
    }

    @Test
    void applicationStopsBeforeCreatingBeansWithoutARole() {
        // No datasource or broker is reachable here: failing on the role, not on a connection,
        // proves the guard runs first.
        assertThatThrownBy(() -> PlatformApplication.application().run("--spring.main.banner-mode=off"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Exactly one process role");
    }

    private static MockEnvironment withProfiles(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }
}
