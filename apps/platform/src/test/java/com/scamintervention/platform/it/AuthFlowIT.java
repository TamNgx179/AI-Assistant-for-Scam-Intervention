package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.common.security.JwtService;
import com.scamintervention.platform.common.security.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P4 over real HTTP against PostgreSQL and Redis containers: register, login, refresh, logout,
 * validation, reuse detection, token tampering, reviewer seed. Rate limits are relaxed in this
 * context; they and the lockout timing are in AuthLimitsIT.
 */
@ApiIntegrationTest
class AuthFlowIT {

    private static final AtomicInteger SEQUENCE = new AtomicInteger((int) (System.nanoTime() % 1_000_000));
    private static final String PASSWORD = "matkhau2024";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtService jwt;

    // ---- AC-1 / EC-5 / R-3 ----

    @Test
    void registerCreatesAUserAndReturnsATokenPair() {
        String local = newPhone();
        HttpResponse<String> response = register(local, PASSWORD, "  Nguyễn Văn A  ");

        assertThat(response.statusCode()).isEqualTo(201);
        String body = response.body();
        assertThat(JsonPath.<String>read(body, "$.tokenType")).isEqualTo("Bearer");
        assertThat(JsonPath.<Integer>read(body, "$.accessTokenExpiresIn")).isEqualTo(900);
        assertThat(JsonPath.<String>read(body, "$.refreshToken")).matches("[A-Za-z0-9_-]{43}");
        assertThat(Instant.parse(JsonPath.read(body, "$.refreshTokenExpiresAt")))
                .isBetween(Instant.now().plus(Duration.ofDays(30)).minusSeconds(60), Instant.now().plus(Duration.ofDays(30)).plusSeconds(60));
        assertThat(JsonPath.<String>read(body, "$.user.role")).isEqualTo("USER");
        assertThat(JsonPath.<String>read(body, "$.user.displayName")).isEqualTo("Nguyễn Văn A");
        assertThat(JsonPath.<String>read(body, "$.user.phoneMasked")).isEqualTo(local.substring(0, 4) + "***" + local.substring(7));
        assertThat(body).doesNotContain(PASSWORD).doesNotContain("password");

        Map<String, Object> row = jdbc.queryForMap(
                "select phone_e164, role, balance_minor, password_hash from app_user where phone_e164 = ?", e164(local));
        assertThat(row.get("role")).isEqualTo("USER");
        assertThat(row.get("balance_minor")).isEqualTo(50_000_000L);
        assertThat((String) row.get("password_hash")).startsWith("$2a$10$").doesNotContain(PASSWORD);
        String refresh = JsonPath.read(body, "$.refreshToken");
        assertThat(jdbc.queryForObject("select count(*) from refresh_token where token_hash = ?", Integer.class, refresh))
                .as("the raw refresh token is never stored").isZero();
        assertThat(jdbc.queryForObject("select count(*) from refresh_token where token_hash = ?", Integer.class, sha256(refresh)))
                .as("only its SHA-256 is").isOne();
    }

    @Test
    void roleAndBalanceInTheBodyAreIgnored() {
        String local = newPhone();
        HttpResponse<String> response = post("/v1/auth/register", "{\"phone\":\"" + local + "\",\"password\":\"" + PASSWORD
                + "\",\"displayName\":\"Hacker\",\"role\":\"REVIEWER\",\"balance\":999999999999,\"balanceMinor\":1}");

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(JsonPath.<String>read(response.body(), "$.user.role")).isEqualTo("USER");
        assertThat(jdbc.queryForObject("select role from app_user where phone_e164 = ?", String.class, e164(local))).isEqualTo("USER");
        assertThat(jdbc.queryForObject("select balance_minor from app_user where phone_e164 = ?", Long.class, e164(local)))
                .isEqualTo(50_000_000L);
    }

    // ---- EC-1 / EC-2 / EC-3 / EC-11 ----

    @Test
    void theSameNumberWrittenDifferentlyCannotRegisterTwice() {
        String local = newPhone();
        assertThat(register(local, PASSWORD, "A").statusCode()).isEqualTo(201);

        HttpResponse<String> again = register("+84 " + local.substring(1, 4) + " " + local.substring(4), PASSWORD, "B");

        assertProblem(again, 409, "PHONE_TAKEN");
    }

    @ParameterizedTest
    @ValueSource(strings = {"02438251234", "+14155552671", "091234567", "0912abc678", ""})
    void invalidPhoneIsRejectedWithItsCode(String phone) {
        HttpResponse<String> response = register(phone, PASSWORD, "A");

        assertProblem(response, 400, "VALIDATION_FAILED");
        assertThat(JsonPath.<List<String>>read(response.body(), "$.errors[?(@.field=='phone')].code"))
                .containsAnyOf("PHONE_INVALID", "REQUIRED");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "abc1234       | PASSWORD_TOO_SHORT",
        "abcdefgh      | PASSWORD_NEEDS_DIGIT",
        "12345678      | PASSWORD_NEEDS_LETTER",
        "' abcdefg1'   | PASSWORD_INVALID_CHARACTERS"
    })
    void weakPasswordIsRejectedWithTheRuleItBreaksAndIsNeverEchoed(String password, String code) {
        HttpResponse<String> response = register(newPhone(), password, "A");

        assertProblem(response, 400, "VALIDATION_FAILED");
        assertThat(JsonPath.<List<String>>read(response.body(), "$.errors[?(@.field=='password')].code")).containsExactly(code);
        assertThat(JsonPath.<List<String>>read(response.body(), "$.errors[?(@.field=='password')].message")).allMatch(m -> !m.isBlank());
        assertThat(response.body()).doesNotContain(password.strip());
    }

    @Test
    void vietnamesePasswordOverSeventyTwoBytesIsTooLong() {
        HttpResponse<String> response = register(newPhone(), "ặ".repeat(30) + "1", "A");

        assertThat(JsonPath.<List<String>>read(response.body(), "$.errors[?(@.field=='password')].code"))
                .containsExactly("PASSWORD_TOO_LONG");
    }

    @Test
    void badDisplayNameAndMissingFieldsAreReported() {
        HttpResponse<String> response = post("/v1/auth/register", "{\"phone\":\"" + newPhone() + "\",\"displayName\":\"   \"}");

        assertProblem(response, 400, "VALIDATION_FAILED");
        assertThat(JsonPath.<List<String>>read(response.body(), "$.errors[?(@.field=='displayName')].code"))
                .containsExactly("DISPLAY_NAME_INVALID");
        assertThat(JsonPath.<List<String>>read(response.body(), "$.errors[?(@.field=='password')].code"))
                .containsExactly("REQUIRED");
    }

    @Test
    void malformedJsonOrWrongTypesAreMalformedRequest() {
        assertProblem(post("/v1/auth/register", "{\"phone\": \"0912"), 400, "MALFORMED_REQUEST");
        assertProblem(post("/v1/auth/login", "{\"phone\":[1,2],\"password\":{}}"), 400, "MALFORMED_REQUEST");
        HttpResponse<String> response = post("/v1/auth/login", "not json at all");
        assertProblem(response, 400, "MALFORMED_REQUEST");
        assertThat(response.body()).doesNotContain("Exception").doesNotContain("at com.");
    }

    // ---- EC-4 ----

    @Test
    void tenConcurrentSignUpsForOneNumberCreateExactlyOneAccount() throws Exception {
        String local = newPhone();
        String[] formats = {local, "+84" + local.substring(1), "84" + local.substring(1),
            local.substring(0, 4) + " " + local.substring(4, 7) + " " + local.substring(7)};
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
            for (int i = 0; i < 10; i++) {
                String phone = formats[i % formats.length];
                results.add(pool.submit(() -> {
                    start.await();
                    return register(phone, PASSWORD, "Racer").statusCode();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get(30, TimeUnit.SECONDS));
            }
            assertThat(Collections.frequency(statuses, 201)).isEqualTo(1);
            assertThat(Collections.frequency(statuses, 409)).isEqualTo(9);
        }
        assertThat(jdbc.queryForObject("select count(*) from app_user where phone_e164 = ?", Integer.class, e164(local))).isOne();
    }

    // ---- AC-2 / R-4 ----

    @Test
    void loginWorksWithAnyFormatAndFailuresLookIdentical() {
        String local = newPhone();
        register(local, PASSWORD, "A");

        HttpResponse<String> ok = post("/v1/auth/login", login("+84" + local.substring(1), PASSWORD));
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(ok.body(), "$.accessToken")).isNotBlank();

        HttpResponse<String> wrongPassword = post("/v1/auth/login", login(local, "wrong-pass-1"));
        HttpResponse<String> unknownNumber = post("/v1/auth/login", login(newPhone(), PASSWORD));
        HttpResponse<String> notAPhone = post("/v1/auth/login", login("hello", PASSWORD));
        for (HttpResponse<String> failure : List.of(wrongPassword, unknownNumber, notAPhone)) {
            assertProblem(failure, 401, "INVALID_CREDENTIALS");
            assertThat(withoutVolatileFields(failure.body())).isEqualTo(withoutVolatileFields(wrongPassword.body()));
        }
    }

    @Test
    void anUnknownNumberIsNotMeasurablyFasterThanAWrongPassword() {
        String local = newPhone();
        register(local, PASSWORD, "A");
        List<Long> wrong = new ArrayList<>();
        List<Long> unknown = new ArrayList<>();
        for (int i = 0; i < 4; i++) { // 4 < lockout threshold of 5
            wrong.add(timeMillis(() -> post("/v1/auth/login", login(local, "wrong-pass-" + 1))));
            unknown.add(timeMillis(() -> post("/v1/auth/login", login(newPhone(), PASSWORD))));
        }
        // Without the dummy BCrypt an unknown number answers in a few ms versus ~50-100 ms.
        assertThat(median(unknown)).isGreaterThanOrEqualTo(median(wrong) / 2);
    }

    // ---- AC-3 / EC-7 ----

    @Test
    void refreshRotatesAndReuseRevokesTheWholeFamily() {
        String first = JsonPath.read(register(newPhone(), PASSWORD, "A").body(), "$.refreshToken");

        HttpResponse<String> rotated = post("/v1/auth/refresh", refresh(first));
        assertThat(rotated.statusCode()).isEqualTo(200);
        String second = JsonPath.read(rotated.body(), "$.refreshToken");
        assertThat(second).isNotEqualTo(first);
        assertThat(Instant.parse(JsonPath.read(rotated.body(), "$.refreshTokenExpiresAt")))
                .isAfter(Instant.now().plus(Duration.ofDays(30)).minusSeconds(60));

        // The stolen-and-replayed old token: refused, and the family is burned.
        assertProblem(post("/v1/auth/refresh", refresh(first)), 401, "REFRESH_TOKEN_REUSED");
        assertProblem(post("/v1/auth/refresh", refresh(second)), 401, "REFRESH_TOKEN_REUSED");
    }

    @Test
    void unknownOrMalformedRefreshTokensAreInvalid() {
        assertProblem(post("/v1/auth/refresh", refresh("A".repeat(43))), 401, "INVALID_REFRESH_TOKEN");
        assertProblem(post("/v1/auth/refresh", refresh("short")), 401, "INVALID_REFRESH_TOKEN");
        assertProblem(post("/v1/auth/refresh", "{}"), 400, "VALIDATION_FAILED");
    }

    @Test
    void anExpiredRefreshTokenIsInvalid() {
        String token = JsonPath.read(register(newPhone(), PASSWORD, "A").body(), "$.refreshToken");
        int updated = jdbc.update("update refresh_token set expires_at = now() - interval '1 second' where token_hash = ?",
                sha256(token));
        assertThat(updated).isOne();

        assertProblem(post("/v1/auth/refresh", refresh(token)), 401, "INVALID_REFRESH_TOKEN");
    }

    // ---- AC-4 / AC-5 / EC-8 ----

    @Test
    void accessTokenOpensProtectedRoutesAndIdentifiesTheCaller() {
        String body = register(newPhone(), PASSWORD, "A").body();
        String access = JsonPath.read(body, "$.accessToken");
        String userId = JsonPath.read(body, "$.user.id");

        HttpResponse<String> me = Http.send(Http.bearer(Http.get(port, "/test-probe/me"), access));

        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(me.body()).isEqualTo(userId + " USER");
    }

    @Test
    void tamperedExpiredOrMissingTokensAreUnauthorized() {
        String access = JsonPath.read(register(newPhone(), PASSWORD, "A").body(), "$.accessToken");
        String[] parts = access.split("\\.");
        String tampered = parts[0] + "." + parts[1] + "." + (parts[2].charAt(0) == 'A' ? "B" : "A") + parts[2].substring(1);
        String noneAlg = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes())
                + "." + parts[1] + ".";

        for (String bad : new String[] {tampered, noneAlg, "garbage", ""}) {
            HttpResponse<String> response = Http.send(Http.bearer(Http.get(port, "/test-probe/ok"), bad));
            assertProblem(response, 401, "UNAUTHORIZED");
        }
        assertProblem(Http.send(Http.get(port, "/test-probe/ok")), 401, "UNAUTHORIZED");
    }

    @Test
    void userTokenOnAReviewerRouteIsForbidden() {
        String access = JsonPath.read(register(newPhone(), PASSWORD, "A").body(), "$.accessToken");

        assertProblem(Http.send(Http.bearer(Http.get(port, "/test-probe/reviewer"), access)), 403, "FORBIDDEN");
    }

    @Test
    void logoutEndsTheSession() {
        String body = register(newPhone(), PASSWORD, "A").body();
        String access = JsonPath.read(body, "$.accessToken");
        String refreshToken = JsonPath.read(body, "$.refreshToken");

        assertProblem(post("/v1/auth/logout", refresh(refreshToken)), 401, "UNAUTHORIZED");
        HttpResponse<String> logout = Http.send(Http.authedPostJson(port, access, "/v1/auth/logout", refresh(refreshToken)));

        assertThat(logout.statusCode()).isEqualTo(204);
        // A logged-out token is simply invalid; it is not reported as theft.
        assertProblem(post("/v1/auth/refresh", refresh(refreshToken)), 401, "INVALID_REFRESH_TOKEN");
        // Logging out again, or with someone else's token, says nothing either.
        assertThat(Http.send(Http.authedPostJson(port, access, "/v1/auth/logout", refresh(refreshToken))).statusCode()).isEqualTo(204);
    }

    @Test
    void logoutCannotRevokeAnotherUsersSession() {
        String victimRefresh = JsonPath.read(register(newPhone(), PASSWORD, "Victim").body(), "$.refreshToken");
        String attacker = JsonPath.read(register(newPhone(), PASSWORD, "Attacker").body(), "$.accessToken");

        assertThat(Http.send(Http.authedPostJson(port, attacker, "/v1/auth/logout", refresh(victimRefresh))).statusCode())
                .isEqualTo(204);
        assertThat(post("/v1/auth/refresh", refresh(victimRefresh)).statusCode()).isEqualTo(200);
    }

    // ---- AC-7 ----

    @Test
    void seededReviewerLogsInAsReviewer() {
        HttpResponse<String> response = post("/v1/auth/login",
                login(TestProperties.REVIEWER_PHONE_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(response.body(), "$.user.role")).isEqualTo("REVIEWER");
        String access = JsonPath.read(response.body(), "$.accessToken");
        assertThat(jwt.decoder().decode(access).getClaimAsString("role")).isEqualTo("REVIEWER");
        assertThat(Http.send(Http.bearer(Http.get(port, "/test-probe/reviewer"), access)).statusCode()).isEqualTo(200);
    }

    // ---- R-5 ----

    @Test
    void databaseConstraintsRejectWhatTheCodeShouldNeverWrite() {
        assertThatThrownBy(() -> jdbc.update("insert into app_user values (?, '0912345678', 'x', 'A', 'USER', 0, now(), now(), 0)",
                UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into app_user values (?, '+84900000001', 'x', 'A', 'ADMIN', 0, now(), now(), 0)",
                UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into app_user values (?, '+84900000002', 'x', 'A', 'USER', -1, now(), now(), 0)",
                UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---- helpers ----

    /** A fresh, valid Vietnamese mobile number (090 + 7 digits) unique within the run. */
    static String newPhone() {
        return "090" + String.format("%07d", SEQUENCE.incrementAndGet() % 10_000_000);
    }

    private static String e164(String local) {
        return "+84" + local.substring(1);
    }

    private HttpResponse<String> register(String phone, String password, String name) {
        return post("/v1/auth/register", "{\"phone\":\"" + phone + "\",\"password\":\"" + password
                + "\",\"displayName\":\"" + name + "\"}");
    }

    private HttpResponse<String> post(String path, String json) {
        return Http.send(Http.postJson(port, path, json));
    }

    private static String login(String phone, String password) {
        return "{\"phone\":\"" + phone + "\",\"password\":\"" + password + "\"}";
    }

    private static String refresh(String token) {
        return "{\"refreshToken\":\"" + token + "\"}";
    }

    static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String withoutVolatileFields(String body) {
        return body.replaceAll("\"correlationId\":\"[^\"]*\"", "").replaceAll("\"instance\":\"[^\"]*\"", "");
    }

    private static long timeMillis(Runnable call) {
        long started = System.nanoTime();
        call.run();
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    private static long median(List<Long> values) {
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return sorted.get(sorted.size() / 2);
    }

    static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo(code);
    }
}
