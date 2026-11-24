package com.scamintervention.platform.it;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

import com.scamintervention.platform.common.security.CurrentUser;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Test-only endpoints: there is no business endpoint yet, so the error handling and the
 * correlation filter are exercised through these. Not on the main classpath.
 */
@RestController
@Profile("api")
@RequestMapping("/test-probe")
class ProbeController {

    static final String INTERNAL_DETAIL = "jdbc password=internal-secret-detail host=10.0.0.5";

    record ProbeRequest(@NotBlank String name, @Positive int amount) {
    }

    @GetMapping("/ok")
    String ok() {
        return "ok";
    }

    @PostMapping("/echo")
    ProbeRequest echo(@Valid @RequestBody ProbeRequest request) {
        return request;
    }

    /** Echoes the caller resolved from the token (CurrentUser). */
    @GetMapping("/me")
    String me(CurrentUser user) {
        return user.id() + " " + user.role();
    }

    @GetMapping("/reviewer")
    @PreAuthorize("hasRole('REVIEWER')")
    String reviewerOnly() {
        return "reviewer";
    }

    @GetMapping("/boom")
    String boom() {
        throw new IllegalStateException(INTERNAL_DETAIL);
    }
}
