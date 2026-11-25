package com.scamintervention.platform.features.auth;

import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.features.auth.dto.GoogleChallengeResponse;
import com.scamintervention.platform.features.auth.dto.GoogleSignInRequest;
import com.scamintervention.platform.features.auth.dto.LoginRequest;
import com.scamintervention.platform.features.auth.dto.LogoutRequest;
import com.scamintervention.platform.features.auth.dto.PasswordOtpRequest;
import com.scamintervention.platform.features.auth.dto.PasswordOtpVerifyRequest;
import com.scamintervention.platform.features.auth.dto.PasswordResetRequest;
import com.scamintervention.platform.features.auth.dto.RefreshRequest;
import com.scamintervention.platform.features.auth.dto.RegisterRequest;
import com.scamintervention.platform.features.auth.dto.TokenResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /v1/auth}: everything is public except logout, which needs an access token. The client IP
 * is taken from the connection (behind a proxy, enable forward-headers-strategy).
 */
@RestController
@Profile("api")
@RequestMapping("/v1/auth")
class AuthController {

    private static final Map<String, String> OTP_ACCEPTED = Map.of("status", "ACCEPTED",
            "message", "Nếu email này có tài khoản, mã OTP đã được gửi. Vui lòng kiểm tra hộp thư (kể cả mục Spam).");

    private final AuthService auth;
    private final GoogleSignInService google;

    AuthController(AuthService auth, GoogleSignInService google) {
        this.auth = auth;
        this.google = google;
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

    @PostMapping("/password/otp")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> requestPasswordOtp(@Valid @RequestBody PasswordOtpRequest request, HttpServletRequest http) {
        auth.requestPasswordOtp(request.email(), http.getRemoteAddr());
        return OTP_ACCEPTED;
    }

    @PostMapping("/password/otp/verify")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verifyPasswordOtp(@Valid @RequestBody PasswordOtpVerifyRequest request, HttpServletRequest http) {
        auth.verifyPasswordOtp(request.email(), request.otp(), http.getRemoteAddr());
    }

    @PostMapping("/password/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetPassword(@Valid @RequestBody PasswordResetRequest request, HttpServletRequest http) {
        auth.resetPassword(request, http.getRemoteAddr());
    }

    @PostMapping("/google/start")
    GoogleChallengeResponse googleStart(HttpServletRequest http) {
        return google.start(http.getRemoteAddr());
    }

    /** 201 when the Google account created a new user, 200 when it signed in to an existing one. */
    @PostMapping("/google")
    ResponseEntity<TokenResponse> google(@Valid @RequestBody GoogleSignInRequest request, HttpServletRequest http) {
        GoogleSignInService.SignIn result = google.signIn(request.challengeId(), request.idToken(), http.getRemoteAddr());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.tokens());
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
