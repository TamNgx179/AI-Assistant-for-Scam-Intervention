package com.scamintervention.platform.features.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.features.auth.dto.AuthConstraints.DisplayName;
import com.scamintervention.platform.features.auth.dto.AuthConstraints.Username;
import com.scamintervention.platform.features.auth.dto.LookupResponse;
import com.scamintervention.platform.features.auth.dto.MeResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code /v1/me} (own profile) and {@code /v1/accounts/lookup} (find a recipient). */
@RestController
@Profile("api")
class ProfileController {

    private final ProfileService profiles;

    ProfileController(ProfileService profiles) {
        this.profiles = profiles;
    }

    /** Only the display name; any other field (role, balance, email, ...) is ignored. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record UpdateMeRequest(@NotNull @DisplayName String displayName) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChooseUsernameRequest(@NotNull @Username String username) {
    }

    @GetMapping("/v1/me")
    MeResponse me(CurrentUser user) {
        return profiles.me(user.id());
    }

    @PatchMapping("/v1/me")
    MeResponse update(@Valid @RequestBody UpdateMeRequest request, CurrentUser user) {
        return profiles.rename(user.id(), request.displayName());
    }

    @PutMapping("/v1/me/username")
    MeResponse chooseUsername(@Valid @RequestBody ChooseUsernameRequest request, CurrentUser user) {
        return profiles.chooseUsername(user.id(), request.username());
    }

    @GetMapping("/v1/accounts/lookup")
    @PreAuthorize("hasRole('USER')")
    LookupResponse lookup(@RequestParam(name = "q", required = false) String query, CurrentUser user) {
        return profiles.lookup(user.id(), query);
    }
}
