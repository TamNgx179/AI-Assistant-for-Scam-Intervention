package com.scamintervention.platform.features.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.features.auth.dto.LoginRequest;
import com.scamintervention.platform.features.auth.dto.LogoutRequest;
import com.scamintervention.platform.features.auth.dto.RefreshRequest;
import com.scamintervention.platform.features.auth.dto.RegisterRequest;
import com.scamintervention.platform.features.auth.dto.TokenResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /v1/auth}: register, login and refresh are public; logout needs an access token. The
 * client IP is taken from the connection (behind a proxy, enable forward-headers-strategy).
 */
@RestController
@Profile("api")
@RequestMapping("/v1/auth")
class AuthController {

    private final AuthService auth;

    AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    TokenResponse register(@Valid @RequestBody RegisterRequest request, HttpServletRequest http) {
        return auth.register(request, http.getRemoteAddr());
    }

    @PostMapping("/login")
    TokenResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        return auth.login(request, http.getRemoteAddr());
    }

    @PostMapping("/refresh")
    TokenResponse refresh(@Valid @RequestBody RefreshRequest request) {
        return auth.refresh(request.refreshToken());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@Valid @RequestBody LogoutRequest request, CurrentUser user) {
        auth.logout(request.refreshToken(), user.id());
    }
}
