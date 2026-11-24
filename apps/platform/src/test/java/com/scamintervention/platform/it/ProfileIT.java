package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.common.security.JwtService;
import com.scamintervention.platform.common.security.Role;
import com.scamintervention.platform.features.auth.schema.UserEntity;
import com.scamintervention.platform.features.auth.schema.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P5 over real HTTP on PostgreSQL: username at sign-up and once for Google accounts, unique
 * account numbers, /v1/me read and rename (nothing else changes), recipient lookup by username,
 * account number and QR payload.
 */
@ApiIntegrationTest
class ProfileIT {

    private static final String PASSWORD = "matkhau2024";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserRepository users;

    @Autowired
    JwtService jwt;

    // ---- AC-1 ----

    @Test
    void signUpGivesAUsernameAUniqueAccountNumberAndAQrThatPointsOnlyToThatUser() {
        String username = AuthFlowIT.newUsername();
        HttpResponse<String> registered = register(AuthFlowIT.newEmail(), "  " + username.toUpperCase(java.util.Locale.ROOT) + " ");
        assertThat(registered.statusCode()).as(registered.body()).isEqualTo(201);
        String access = JsonPath.read(registered.body(), "$.accessToken");

        HttpResponse<String> me = get("/v1/me", access);

        assertThat(me.statusCode()).isEqualTo(200);
        String accountNumber = JsonPath.read(me.body(), "$.accountNumber");
        assertThat(accountNumber).matches("[1-9][0-9]{9}");
        assertThat(JsonPath.<String>read(me.body(), "$.username")).isEqualTo(username);
        assertThat(JsonPath.<Boolean>read(me.body(), "$.usernameRequired")).isFalse();
        assertThat(JsonPath.<String>read(me.body(), "$.qrPayload")).isEqualTo("frauddetection://pay?account=" + accountNumber);
        assertThat(JsonPath.<Number>read(me.body(), "$.balanceMinor").longValue()).isEqualTo(50_000_000L);
        assertThat(JsonPath.<Boolean>read(me.body(), "$.hasPassword")).isTrue();
        assertThat(JsonPath.<Boolean>read(me.body(), "$.googleLinked")).isFalse();
        assertThat(me.body()).doesNotContain("\"role\"").doesNotContain("password_hash");

        // The QR resolves to exactly this user and nobody else.
        HttpResponse<String> scanned = get("/v1/accounts/lookup?q=" + encode(JsonPath.read(me.body(), "$.qrPayload")),
                newUserToken());
        assertThat(JsonPath.<String>read(scanned.body(), "$.username")).isEqualTo(username);
        assertThat(jdbc.queryForObject("select count(*) from app_user where account_number = ?", Integer.class, accountNumber))
                .isOne();
    }

    @Test
    void everyAccountNumberIsDistinctAndTheDatabaseRefusesADuplicate() {
        for (int i = 0; i < 5; i++) {
            register(AuthFlowIT.newEmail(), AuthFlowIT.newUsername());
        }
        assertThat(jdbc.queryForObject("select count(*) - count(distinct account_number) from app_user", Integer.class)).isZero();

        List<String> two = jdbc.queryForList("select account_number from app_user limit 2", String.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                "update app_user set account_number = ? where account_number = ?", two.get(0), two.get(1)))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    // ---- P5 EC-1 / EC-2 ----

    @Test
    void signUpWithoutOrWithABadUsernameCreatesNothing() {
        String email = AuthFlowIT.newEmail();
        HttpResponse<String> missing = Http.send(Http.postJson(port, "/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\",\"displayName\":\"A\"}"));
        assertProblem(missing, 400, "VALIDATION_FAILED");
        assertThat(JsonPath.<List<String>>read(missing.body(), "$.errors[?(@.field=='username')].code")).containsExactly("REQUIRED");

        for (String bad : List.of("ab", "1abc", "a..b", "abc.", "Có Dấu", "admin")) {
            HttpResponse<String> response = register(email, bad);
            assertThat(JsonPath.<List<String>>read(response.body(), "$.errors[?(@.field=='username')].code"))
                    .as(bad).containsExactly("USERNAME_INVALID");
        }
        assertThat(jdbc.queryForObject("select count(*) from app_user where email = ?", Integer.class, email)).isZero();
    }

    @Test
    void aUsernameIsUniqueWhateverItsCase() {
        String username = AuthFlowIT.newUsername();
        assertThat(register(AuthFlowIT.newEmail(), username).statusCode()).isEqualTo(201);

        assertProblem(register(AuthFlowIT.newEmail(), username.toUpperCase(java.util.Locale.ROOT)), 409, "USERNAME_TAKEN");
    }

    @Test
    void concurrentSignUpsForOneUsernameCreateExactlyOneAccount() throws Exception {
        String username = AuthFlowIT.newUsername();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 8; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return register(AuthFlowIT.newEmail(), username).statusCode();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get(30, TimeUnit.SECONDS));
            }
            assertThat(Collections.frequency(statuses, 201)).isEqualTo(1);
            assertThat(Collections.frequency(statuses, 409)).isEqualTo(7);
        }
        assertThat(jdbc.queryForObject("select count(*) from app_user where username = ?", Integer.class, username)).isOne();
    }

    // ---- AC-2 / P5 EC-3 ----

    @Test
    void aGoogleAccountChoosesItsUsernameExactlyOnce() {
        UserEntity google = users.save(UserEntity.withGoogle(AuthFlowIT.newEmail(), "sub-" + AuthFlowIT.newUsername(),
                AuthFlowIT.newAccountNumber(), "Google User", 0, Instant.now()));
        String access = jwt.issue(google.getId(), Role.USER).value();
        assertThat(JsonPath.<Boolean>read(get("/v1/me", access).body(), "$.usernameRequired")).isTrue();
        String username = AuthFlowIT.newUsername();

        HttpResponse<String> chosen = put("/v1/me/username", access, "{\"username\":\"" + username + "\"}");

        assertThat(chosen.statusCode()).as(chosen.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(chosen.body(), "$.username")).isEqualTo(username);
        assertThat(JsonPath.<Boolean>read(chosen.body(), "$.usernameRequired")).isFalse();
        assertProblem(put("/v1/me/username", access, "{\"username\":\"" + AuthFlowIT.newUsername() + "\"}"),
                409, "USERNAME_ALREADY_SET");
        assertThat(jdbc.queryForObject("select username from app_user where id = ?", String.class, google.getId()))
                .isEqualTo(username);
    }

    @Test
    void aGoogleAccountCannotTakeSomeoneElsesUsername() {
        String taken = AuthFlowIT.newUsername();
        register(AuthFlowIT.newEmail(), taken);
        UserEntity google = users.save(UserEntity.withGoogle(AuthFlowIT.newEmail(), "sub-" + AuthFlowIT.newUsername(),
                AuthFlowIT.newAccountNumber(), "Google User", 0, Instant.now()));

        assertProblem(put("/v1/me/username", jwt.issue(google.getId(), Role.USER).value(), "{\"username\":\"" + taken + "\"}"),
                409, "USERNAME_TAKEN");
    }

    // ---- AC-3 / P5 EC-4 ----

    @Test
    void patchMeChangesOnlyTheDisplayName() {
        HttpResponse<String> registered = register(AuthFlowIT.newEmail(), AuthFlowIT.newUsername());
        String access = JsonPath.read(registered.body(), "$.accessToken");
        String userId = JsonPath.read(registered.body(), "$.user.id");
        Map<String, Object> before = jdbc.queryForMap(
                "select role, balance_minor, email, username, account_number from app_user where id = ?::uuid", userId);

        HttpResponse<String> patched = patch("/v1/me", access, "{\"displayName\":\"  Tên Mới  \",\"role\":\"REVIEWER\","
                + "\"balanceMinor\":999999999999,\"balance\":1,\"email\":\"x@example.com\",\"username\":\"hacker\","
                + "\"accountNumber\":\"1111111111\"}");

        assertThat(patched.statusCode()).as(patched.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(patched.body(), "$.displayName")).isEqualTo("Tên Mới");
        assertThat(jdbc.queryForMap("select role, balance_minor, email, username, account_number from app_user where id = ?::uuid",
                userId)).isEqualTo(before);
        assertThat(jdbc.queryForObject("select display_name from app_user where id = ?::uuid", String.class, userId))
                .isEqualTo("Tên Mới");
    }

    @Test
    void aBadOrMissingDisplayNameIsRejected() {
        String access = newUserToken();
        HttpResponse<String> blank = patch("/v1/me", access, "{\"displayName\":\"   \"}");
        assertProblem(blank, 400, "VALIDATION_FAILED");
        assertThat(JsonPath.<List<String>>read(blank.body(), "$.errors[?(@.field=='displayName')].code"))
                .containsExactly("DISPLAY_NAME_INVALID");
        assertProblem(patch("/v1/me", access, "{\"displayName\":\"" + "a".repeat(81) + "\"}"), 400, "VALIDATION_FAILED");
        HttpResponse<String> missing = patch("/v1/me", access, "{}");
        assertThat(JsonPath.<List<String>>read(missing.body(), "$.errors[?(@.field=='displayName')].code"))
                .containsExactly("REQUIRED");
    }

    @Test
    void meNeedsAToken() {
        assertProblem(Http.send(Http.get(port, "/v1/me")), 401, "UNAUTHORIZED");
    }

    // ---- AC-4 / P5 EC-5 / EC-6 ----

    @Test
    void lookupFindsTheSameUserByUsernameAtUsernameAccountNumberAndQr() {
        String username = AuthFlowIT.newUsername();
        HttpResponse<String> target = register(AuthFlowIT.newEmail(), username);
        String accountNumber = JsonPath.read(target.body(), "$.user.accountNumber");
        String caller = newUserToken();

        for (String q : List.of(username, "@" + username, username.toUpperCase(java.util.Locale.ROOT), accountNumber,
                " " + accountNumber + " ", "frauddetection://pay?account=" + accountNumber)) {
            HttpResponse<String> found = get("/v1/accounts/lookup?q=" + encode(q), caller);
            assertThat(found.statusCode()).as(q).isEqualTo(200);
            assertThat(JsonPath.<String>read(found.body(), "$.accountNumber")).isEqualTo(accountNumber);
            assertThat(JsonPath.<String>read(found.body(), "$.username")).isEqualTo(username);
            assertThat(JsonPath.<String>read(found.body(), "$.displayName")).isEqualTo("Người Nhận");
            assertThat(JsonPath.<Boolean>read(found.body(), "$.self")).isFalse();
            assertThat(found.body()).doesNotContain("@example.com").doesNotContain("balance").doesNotContain("\"id\"");
        }
    }

    @Test
    void lookupRejectsMalformedQueriesAndReportsUnknownOnes() {
        String caller = newUserToken();
        for (String bad : List.of("", "123456789", "12345678901", "0123456789", "otherapp://pay?account=1234567890",
                "frauddetection://pay?account=12", "a b")) {
            assertProblem(get("/v1/accounts/lookup?q=" + encode(bad), caller), 400, "LOOKUP_QUERY_INVALID");
        }
        assertProblem(get("/v1/accounts/lookup", caller), 400, "LOOKUP_QUERY_INVALID");
        assertProblem(get("/v1/accounts/lookup?q=" + AuthFlowIT.newUsername(), caller), 404, "ACCOUNT_NOT_FOUND");
        assertProblem(get("/v1/accounts/lookup?q=admin", caller), 404, "ACCOUNT_NOT_FOUND");
    }

    @Test
    void lookingUpYourselfSaysSo() {
        HttpResponse<String> registered = register(AuthFlowIT.newEmail(), AuthFlowIT.newUsername());
        String access = JsonPath.read(registered.body(), "$.accessToken");

        HttpResponse<String> self = get("/v1/accounts/lookup?q=" + JsonPath.read(registered.body(), "$.user.accountNumber"), access);

        assertThat(JsonPath.<Boolean>read(self.body(), "$.self")).isTrue();
    }

    @Test
    void reviewersCannotLookUpAccounts() {
        HttpResponse<String> login = Http.send(Http.postJson(port, "/v1/auth/login",
                AuthFlowIT.login(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE)));
        String reviewer = JsonPath.read(login.body(), "$.accessToken");

        assertProblem(get("/v1/accounts/lookup?q=someone", reviewer), 403, "FORBIDDEN");
        assertThat(get("/v1/me", reviewer).statusCode()).isEqualTo(200);
    }

    // ---- helpers ----

    private String newUserToken() {
        return JsonPath.read(register(AuthFlowIT.newEmail(), AuthFlowIT.newUsername()).body(), "$.accessToken");
    }

    private HttpResponse<String> register(String email, String username) {
        return Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                + "\",\"displayName\":\"Người Nhận\",\"username\":\"" + username + "\"}"));
    }

    private HttpResponse<String> get(String path, String access) {
        return Http.send(Http.bearer(Http.get(port, path), access));
    }

    private HttpResponse<String> patch(String path, String access, String json) {
        return Http.send(Http.bearer(Http.postJson(port, path, json).method("PATCH",
                java.net.http.HttpRequest.BodyPublishers.ofString(json)), access));
    }

    private HttpResponse<String> put(String path, String access, String json) {
        return Http.send(Http.bearer(Http.postJson(port, path, json).PUT(
                java.net.http.HttpRequest.BodyPublishers.ofString(json)), access));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
