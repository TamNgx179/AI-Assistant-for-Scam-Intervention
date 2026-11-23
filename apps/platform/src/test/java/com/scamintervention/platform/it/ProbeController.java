package com.scamintervention.platform.it;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

import org.springframework.context.annotation.Profile;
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

    @GetMapping("/boom")
    String boom() {
        throw new IllegalStateException(INTERNAL_DETAIL);
    }
}
