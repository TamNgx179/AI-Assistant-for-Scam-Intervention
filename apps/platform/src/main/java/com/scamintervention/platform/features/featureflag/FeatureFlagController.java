package com.scamintervention.platform.features.featureflag;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;

import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.features.featureflag.dto.ChangeFlagRequest;
import com.scamintervention.platform.features.featureflag.dto.FeaturesResponse;
import com.scamintervention.platform.features.featureflag.dto.FlagChangeResponse;
import com.scamintervention.platform.features.featureflag.dto.FlagResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /v1/features} (public: the sign-up screen needs it before login) and the console's
 * {@code /v1/admin/feature-flags}: REVIEWER and ADMIN read, only ADMIN switches.
 */
@RestController
@Profile("api")
class FeatureFlagController {

    private final FeatureFlags state;
    private final FeatureFlagService flags;

    FeatureFlagController(FeatureFlags state, FeatureFlagService flags) {
        this.state = state;
        this.flags = flags;
    }

    @GetMapping("/v1/features")
    ResponseEntity<FeaturesResponse> features() {
        Map<String, Boolean> features = new LinkedHashMap<>();
        state.all().forEach((feature, enabled) -> features.put(feature.name(), enabled));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new FeaturesResponse(features));
    }

    @GetMapping("/v1/admin/feature-flags")
    @PreAuthorize("hasAnyRole('REVIEWER', 'ADMIN')")
    List<FlagResponse> list() {
        return flags.list();
    }

    @GetMapping("/v1/admin/feature-flags/changes")
    @PreAuthorize("hasAnyRole('REVIEWER', 'ADMIN')")
    List<FlagChangeResponse> history(@RequestParam(defaultValue = "50") int limit) {
        return flags.history(limit);
    }

    @PutMapping("/v1/admin/feature-flags/{key}")
    @PreAuthorize("hasRole('ADMIN')")
    FlagResponse change(@PathVariable String key, @Valid @RequestBody ChangeFlagRequest request, CurrentUser user) {
        return flags.change(key, request, user.id());
    }
}
