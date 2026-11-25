package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Optional;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P8 review web sessions over real HTTP: refresh token only in an HttpOnly SameSite=Strict cookie,
 * REVIEWER only, rotation and reuse detection through the cookie, CSRF header required.
 */
@ApiIntegrationTest
class WebAuthIT {

    private static final String COOKIE = "fd_review_rt";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    // ---- AC-1 ----

    @Test
    void reviewerGetsAnAccessTokenInTheBodyAndTheRefreshTokenOnlyInAStrictHttpOnlyCookie() {
        HttpResponse<String> login = webLogin(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE, true);

        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(login.body(), "$.accessToken")).isNotBlank();
        assertThat(JsonPath.<String>read(login.body(), "$.user.role")).isEqualTo("REVIEWER");
        assertThat(login.body()).doesNotContain("refreshToken");
        String header = setCookie(login).orElseThrow();
        assertThat(header).startsWith(COOKIE + "=").contains("HttpOnly").contains("SameSite=Strict")
                .contains("Path=/v1/auth/web").contains("Secure").containsPattern("Max-Age=259200\\d");
        String access = JsonPath.read(login.body(), "$.accessToken");
        assertThat(Http.send(Http.bearer(Http.get(port, "/test-probe/reviewer"), access)).statusCode()).isEqualTo(200);
    }

    // ---- AC-2 / EC-1 ----

    @Test
    void aUserAccountIsRefusedAndGetsNoSession() {
        String email = AuthFlowIT.newEmail();
        String userId = JsonPath.read(Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\"" + email
                + "\",\"password\":\"matkhau2024\",\"displayName\":\"U\",\"username\":\"" + AuthFlowIT.newUsername() + "\"}")).body(),
                "$.user.id");
        int before = tokensOf(userId);

        HttpResponse<String> login = webLogin(email, "matkhau2024", true);

        assertProblem(login, 403, "REVIEWER_ONLY");
        assertThat(setCookie(login)).isEmpty();
        assertThat(tokensOf(userId)).isEqualTo(before);
        assertProblem(webLogin(email, "wrong-pass-1", true), 401, "INVALID_CREDENTIALS");
    }

    // ---- AC-3 / EC-2 / EC-6 ----

    @Test
    void refreshRotatesThroughTheCookieAndAReplayedCookieEndsTheSession() {
        String first = cookieValue(webLogin(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE, true));

        HttpResponse<String> refreshed = web("/v1/auth/web/refresh", first, true);
        assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(refreshed.body(), "$.accessToken")).isNotBlank();
        String second = cookieValue(refreshed);
        assertThat(second).isNotEqualTo(first);

        HttpResponse<String> replay = web("/v1/auth/web/refresh", first, true);
        assertProblem(replay, 401, "REFRESH_TOKEN_REUSED");
        assertThat(setCookie(replay).orElseThrow()).contains("Max-Age=0");
        assertProblem(web("/v1/auth/web/refresh", second, true), 401, "REFRESH_TOKEN_REUSED");
    }

    @Test
    void logoutEndsTheSessionAndClearsTheCookie() {
        String cookie = cookieValue(webLogin(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE, true));

        HttpResponse<String> logout = web("/v1/auth/web/logout", cookie, true);

        assertThat(logout.statusCode()).isEqualTo(204);
        assertThat(setCookie(logout).orElseThrow()).startsWith(COOKIE + "=;").contains("Max-Age=0");
        assertProblem(web("/v1/auth/web/refresh", cookie, true), 401, "INVALID_REFRESH_TOKEN");
        assertThat(web("/v1/auth/web/logout", null, true).statusCode()).as("logout without a cookie").isEqualTo(204);
    }

    @Test
    void refreshWithoutACookieIsUnauthorizedAndClearsIt() {
        HttpResponse<String> response = web("/v1/auth/web/refresh", null, true);

        assertProblem(response, 401, "INVALID_REFRESH_TOKEN");
        assertThat(setCookie(response).orElseThrow()).contains("Max-Age=0");
    }

    @Test
    void aMobileRefreshTokenOfAUserCannotBecomeAWebSession() {
        String userRefresh = JsonPath.read(Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\"" + AuthFlowIT.newEmail()
                + "\",\"password\":\"matkhau2024\",\"displayName\":\"U\",\"username\":\"" + AuthFlowIT.newUsername() + "\"}")).body(),
                "$.refreshToken");

        HttpResponse<String> response = web("/v1/auth/web/refresh", userRefresh, true);

        assertProblem(response, 403, "REVIEWER_ONLY");
        assertThat(setCookie(response).orElseThrow()).contains("Max-Age=0");
    }

    // ---- EC-3 ----

    @Test
    void everyWebRouteNeedsTheReviewHeader() {
        assertProblem(webLogin(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE, false), 403, "CSRF_HEADER_MISSING");
        String cookie = cookieValue(webLogin(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE, true));

        assertProblem(web("/v1/auth/web/refresh", cookie, false), 403, "CSRF_HEADER_MISSING");
        assertProblem(web("/v1/auth/web/logout", cookie, false), 403, "CSRF_HEADER_MISSING");
        assertThat(web("/v1/auth/web/refresh", cookie, true).statusCode()).as("cookie still valid").isEqualTo(200);
    }

    // ---- helpers ----

    private HttpResponse<String> webLogin(String email, String password, boolean marker) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/auth/web/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(AuthFlowIT.login(email, password)));
        if (marker) {
            request.header("X-Fraud-Review", "1");
        }
        return Http.send(request);
    }

    private HttpResponse<String> web(String path, String cookie, boolean marker) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .POST(HttpRequest.BodyPublishers.noBody());
        if (cookie != null) {
            request.header("Cookie", COOKIE + "=" + cookie);
        }
        if (marker) {
            request.header("X-Fraud-Review", "1");
        }
        return Http.send(request);
    }

    private static Optional<String> setCookie(HttpResponse<String> response) {
        List<String> headers = response.headers().allValues("Set-Cookie");
        return headers.stream().filter(value -> value.startsWith(COOKIE + "=")).findFirst();
    }

    private static String cookieValue(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        String header = setCookie(response).orElseThrow();
        return header.substring(COOKIE.length() + 1, header.indexOf(';'));
    }

    private int tokensOf(String userId) {
        return jdbc.queryForObject("select count(*) from refresh_token where user_id = ?::uuid", Integer.class, userId);
    }
}
