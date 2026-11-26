package com.scamintervention.platform.features.featureflag;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Test helper: sets flags straight in the table and drops the cached snapshot, so a test does not
 * wait for the 5 s refresh. Flags are shared by every IT in a context, so tests switch them back on.
 */
public final class FeatureFlagsTestAccess {

    private FeatureFlagsTestAccess() {
    }

    public static void set(JdbcTemplate jdbc, FeatureFlags flags, Feature feature, boolean enabled) {
        jdbc.update("update feature_flag set enabled = ?, version = version + 1 where flag_key = ?", enabled, feature.name());
        flags.invalidate();
    }

    /** Every flag on, history kept. */
    public static void enableAll(JdbcTemplate jdbc, FeatureFlags flags) {
        jdbc.update("update feature_flag set enabled = true where enabled = false");
        flags.invalidate();
    }
}
