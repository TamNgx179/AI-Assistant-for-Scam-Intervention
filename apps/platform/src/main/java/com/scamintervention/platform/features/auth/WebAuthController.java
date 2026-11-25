package com.scamintervention.platform.features.auth;

import java.time.Duration;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.auth.dto.LoginRequest;
import com.scamintervention.platform.features.auth.dto.TokenResponse;
import com.scamintervention.platform.features.auth.dto.WebSessionResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /v1/auth/web}: sessions for the review web. The refresh token lives only in an HttpOnly,
 * SameSite=Strict cookie scoped to these routes, so page scripts never see it; the access token is
 * returned in the body and kept in memory. Every route also needs {@value #CSRF_HEADER}: another site
 * cannot send a custom header to this origin without a CORS preflight, which the platform never allows.
 */
@RestController
@Profile("api")
@RequestMapping("/v1/auth/web")
class WebAuthController {

    static final String COOKIE = "fd_review_rt";
    static final String COOKIE_PATH = "/v1/auth/web";
    static final String CSRF_HEADER = "X-Fraud-Review";

    private final AuthService auth;
    private final Duration refreshTtl;
    private final boolean secure;

    WebAuthController(AuthService auth, AppProperties properties) {
        this.auth = auth;
        this.refreshTtl = properties.auth().refreshTokenTtl();
        this.secure = properties.auth().webCookieSecure();
    }

    @PostMapping("/login")
    ResponseEntity<WebSessionResponse> login(@RequestHeader(name = CSRF_HEADER, required = false) String marker,
            @Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        requireMarker(marker);
        return session(auth.webLogin(request, http.getRemoteAddr()));
    }

    @PostMapping("/refresh")
    ResponseEntity<WebSessionResponse> refresh(@RequestHeader(name = CSRF_HEADER, required = false) String marker,
            @CookieValue(name = COOKIE, required = false) String refreshToken, HttpServletResponse response) {
        requireMarker(marker);
        try {
            if (refreshToken == null || refreshToken.isBlank()) {
                throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "No review session. Log in again.");
            }
            return session(auth.webRefresh(refreshToken));
        } catch (ApiException failure) {
            // Whatever went wrong, the cookie is useless now: drop it, then let the advice render the problem.
            response.addHeader(HttpHeaders.SET_COOKIE, clear().toString());
            throw failure;
        }
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@RequestHeader(name = CSRF_HEADER, required = false) String marker,
            @CookieValue(name = COOKIE, required = false) String refreshToken) {
        requireMarker(marker);
        if (refreshToken != null && !refreshToken.isBlank()) {
            auth.webLogout(refreshToken);
        }
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, clear().toString()).build();
    }

    private ResponseEntity<WebSessionResponse> session(TokenResponse tokens) {
        ResponseCookie cookie = base(tokens.refreshToken()).maxAge(refreshTtl).build();
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie.toString()).body(WebSessionResponse.of(tokens));
    }

    private ResponseCookie clear() {
        return base("").maxAge(0).build();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(secure).sameSite("Strict").path(COOKIE_PATH);
    }

    private static void requireMarker(String marker) {
        if (!"1".equals(marker)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CSRF_HEADER_MISSING", "This request must come from the review web.");
        }
    }
}
