package com.scamintervention.platform.features.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import com.scamintervention.platform.common.ratelimit.RedisRateLimiter;
import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("api")
@RequestMapping("/v1/me/pin")
@PreAuthorize("hasRole('USER')")
class PinController {
    private final PinService pins;
    private final RedisRateLimiter limiter;
    private final AppProperties.RateLimit limits;

    PinController(PinService pins, RedisRateLimiter limiter, AppProperties properties) {
        this.pins = pins;
        this.limiter = limiter;
        this.limits = properties.auth().rateLimit();
    }

    record Create(@NotNull @Pattern(regexp = "[0-9]{6}") String pin) {
        @Override public String toString() { return "CreatePin[***]"; }
    }
    record Change(@NotNull @Pattern(regexp = "[0-9]{6}") String currentPin,
            @NotNull @Pattern(regexp = "[0-9]{6}") String newPin) {
        @Override public String toString() { return "ChangePin[***]"; }
    }
    record Reset(@NotNull @Pattern(regexp = "[0-9]{6}") String newPin,
            @Size(max = 72) String password, @Pattern(regexp = "[0-9]{6}") String otp) {
        @Override public String toString() { return "ResetPin[***]"; }
    }

    @PutMapping @ResponseStatus(HttpStatus.NO_CONTENT)
    void create(@Valid @RequestBody Create request, CurrentUser user) {
        limit(user);
        pins.create(user.id(), request.pin());
    }

    @PostMapping("/change") @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(@Valid @RequestBody Change request, CurrentUser user) {
        limit(user);
        pins.change(user.id(), request.currentPin(), request.newPin());
    }

    @PostMapping("/reset") @ResponseStatus(HttpStatus.NO_CONTENT)
    void reset(@Valid @RequestBody Reset request, CurrentUser user) {
        limit(user);
        pins.reset(user.id(), request.newPin(), request.password(), request.otp());
    }

    @PostMapping("/reset/otp") @ResponseStatus(HttpStatus.ACCEPTED)
    void requestCode(CurrentUser user) {
        limit(user);
        pins.requestResetCode(user.id());
    }

    private void limit(CurrentUser user) {
        limiter.hit("pin-security", user.id().toString(), limits.accountSecurityPerUser(), limits.accountSecurityWindow())
                .ifPresent(wait -> { throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                        "Too many security requests. Try again later.", wait); });
    }
}
