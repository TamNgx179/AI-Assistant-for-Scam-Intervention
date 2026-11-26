package com.scamintervention.platform.features.auth;

import java.util.List;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.features.auth.dto.AuthConstraints.Username;
import com.scamintervention.platform.features.auth.dto.AvatarRequest;
import com.scamintervention.platform.features.auth.dto.ChangePasswordRequest;
import com.scamintervention.platform.features.auth.dto.DeleteAccountRequest;
import com.scamintervention.platform.features.auth.dto.LookupResponse;
import com.scamintervention.platform.features.auth.dto.MeResponse;
import com.scamintervention.platform.features.auth.dto.SearchResult;
import com.scamintervention.platform.features.auth.dto.TokenResponse;
import com.scamintervention.platform.features.auth.dto.UsernameAvailability;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /v1/me*} (own profile, username, avatar, password, deletion), recipient search / lookup,
 * avatars and the public username check.
 */
@RestController
@Profile("api")
class ProfileController {

    private final ProfileService profiles;
    private final AvatarService avatars;
    private final AuthService auth;
    private final AccountDeletionService deletion;

    ProfileController(ProfileService profiles, AvatarService avatars, AuthService auth, AccountDeletionService deletion) {
        this.profiles = profiles;
        this.avatars = avatars;
        this.auth = auth;
        this.deletion = deletion;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChooseUsernameRequest(@NotNull @Username String username) {
    }

    @GetMapping("/v1/me")
    MeResponse me(CurrentUser user) {
        return profiles.me(user.id());
    }

    /** Choose a username (first time) or change it (once per 30 days). */
    @PutMapping("/v1/me/username")
    MeResponse setUsername(@Valid @RequestBody ChooseUsernameRequest request, CurrentUser user) {
        return profiles.setUsername(user.id(), request.username());
    }

    @PutMapping("/v1/me/avatar")
    MeResponse setAvatar(@Valid @RequestBody AvatarRequest request, CurrentUser user) {
        return avatars.set(user.id(), request.imageBase64());
    }

    @DeleteMapping("/v1/me/avatar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeAvatar(CurrentUser user) {
        avatars.remove(user.id());
    }

    @PostMapping("/v1/me/password")
    TokenResponse changePassword(@Valid @RequestBody ChangePasswordRequest request, CurrentUser user) {
        return auth.changePassword(user.id(), request);
    }

    @PostMapping("/v1/me/deletion")
    @PreAuthorize("hasRole('USER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAccount(@Valid @RequestBody DeleteAccountRequest request, CurrentUser user) {
        deletion.delete(user.id(), request);
    }

    /** Public: used by the sign-up form while typing. */
    @GetMapping("/v1/auth/username-available")
    UsernameAvailability usernameAvailable(@RequestParam(name = "username", required = false) String username,
            HttpServletRequest http) {
        return profiles.availability(username, http.getRemoteAddr());
    }

    @GetMapping("/v1/accounts/search")
    @PreAuthorize("hasRole('USER')")
    List<SearchResult> search(@RequestParam(name = "q", required = false) String query, CurrentUser user) {
        return profiles.search(user.id(), query);
    }

    @GetMapping("/v1/accounts/lookup")
    @PreAuthorize("hasRole('USER')")
    LookupResponse lookup(@RequestParam(name = "q", required = false) String query, CurrentUser user) {
        return profiles.lookup(user.id(), query);
    }

    /** Any signed-in account may load an avatar it was shown; the ETag lets clients revalidate cheaply. */
    @GetMapping("/v1/accounts/{accountNumber}/avatar")
    ResponseEntity<byte[]> avatar(@PathVariable String accountNumber,
            @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        return avatars.find(accountNumber).map(avatar -> {
            String etag = "\"" + avatar.updatedAt().toEpochMilli() + "\"";
            CacheControl cache = CacheControl.maxAge(1, TimeUnit.DAYS).cachePrivate();
            if (etag.equals(ifNoneMatch)) {
                return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).cacheControl(cache).<byte[]>build();
            }
            return ResponseEntity.ok().eTag(etag).cacheControl(cache).contentType(MediaType.IMAGE_JPEG).body(avatar.jpeg());
        }).orElseGet(() -> ResponseEntity.notFound().build());
    }
}
