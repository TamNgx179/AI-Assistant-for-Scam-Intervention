package com.scamintervention.platform;

import java.util.Arrays;
import java.util.List;

import org.springframework.core.env.Environment;

/** The role a platform process runs as, selected by Spring profile. */
public enum ProcessRole {
    API("api"),
    WORKER("worker");

    private final String profile;

    ProcessRole(String profile) {
        this.profile = profile;
    }

    public String profile() {
        return profile;
    }

    /**
     * Resolves the single role from the active profiles.
     *
     * @throws IllegalStateException when no role profile, or more than one, is active
     */
    public static ProcessRole from(Environment environment) {
        List<String> active = Arrays.asList(environment.getActiveProfiles());
        List<ProcessRole> roles = Arrays.stream(values()).filter(role -> active.contains(role.profile)).toList();
        if (roles.size() != 1) {
            throw new IllegalStateException(
                    "Exactly one process role profile must be active: 'api' or 'worker' "
                            + "(set spring.profiles.active / SPRING_PROFILES_ACTIVE). Active profiles: " + active);
        }
        return roles.getFirst();
    }
}
