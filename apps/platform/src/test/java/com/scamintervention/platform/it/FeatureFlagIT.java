package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.imageio.ImageIO;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.features.featureflag.Feature;
import com.scamintervention.platform.features.featureflag.FeatureFlags;
import com.scamintervention.platform.features.featureflag.FeatureFlagsTestAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P10 over real HTTP on PostgreSQL and Redis: the public flag list, the console routes (REVIEWER
 * reads, ADMIN switches, history, version conflicts) and every server-side guard.
 */
@ApiIntegrationTest
class FeatureFlagIT {

    private static final String PASSWORD = "matkhau2024";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    FeatureFlags flags;

    record Account(String id, String access, String username) {
    }

    /** Flags are shared by every IT in this context: always leave them on. */
    @AfterEach
    void switchEverythingBackOn() {
        FeatureFlagsTestAccess.enableAll(jdbc, flags);
    }

    // ---- rule 4 ----

    @Test
    void theAppReadsEveryFlagWithoutATokenAndNothingElse() {
        HttpResponse<String> response = Http.send(Http.get(port, "/v1/features"));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        for (Feature feature : Feature.values()) {
            assertThat(JsonPath.<Boolean>read(response.body(), "$.features." + feature.name())).as(feature.name()).isTrue();
        }
        assertThat(response.body()).doesNotContain("reason").doesNotContain("updatedBy").doesNotContain("@");
    }

    // ---- rule 8–10 / AC-1 (server half) / AC-5 / EC-2 ----

    @Test
    void anAdminSwitchesAFlagWithAReasonAndEveryoneSeesItAtOnce() {
        String admin = adminToken();
        long version = version(admin, "RECIPIENT_SEARCH");
        Account caller = newAccount();
        Account other = newAccount();
        assertThat(search(caller, other.username().substring(0, 6)).statusCode()).isEqualTo(200);

        HttpResponse<String> off = put(admin, "RECIPIENT_SEARCH", false, version, "  Đang điều tra lạm dụng tìm kiếm  ");

        assertThat(off.statusCode()).as(off.body()).isEqualTo(200);
        assertThat(JsonPath.<Boolean>read(off.body(), "$.enabled")).isFalse();
        assertThat(JsonPath.<Integer>read(off.body(), "$.version")).isEqualTo((int) version + 1);
        assertThat(JsonPath.<String>read(off.body(), "$.updatedBy")).isEqualTo(TestProperties.ADMIN_EMAIL_VALUE);
        assertThat(JsonPath.<Boolean>read(Http.send(Http.get(port, "/v1/features")).body(), "$.features.RECIPIENT_SEARCH"))
                .isFalse();

        // The guard: search is refused with the flag key; an exact lookup still finds the person.
        HttpResponse<String> refused = search(caller, other.username().substring(0, 6));
        assertProblem(refused, 403, "FEATURE_DISABLED");
        assertThat(JsonPath.<String>read(refused.body(), "$.feature")).isEqualTo("RECIPIENT_SEARCH");
        HttpResponse<String> lookup = Http.send(Http.bearer(Http.get(port, "/v1/accounts/lookup?q=" + other.username()),
                caller.access()));
        assertThat(lookup.statusCode()).as(lookup.body()).isEqualTo(200);

        // History: newest first, trimmed reason, the admin's email.
        HttpResponse<String> history = Http.send(Http.bearer(Http.get(port, "/v1/admin/feature-flags/changes?limit=1"), admin));
        assertThat(history.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<List<Object>>read(history.body(), "$")).hasSize(1);
        assertThat(JsonPath.<String>read(history.body(), "$[0].key")).isEqualTo("RECIPIENT_SEARCH");
        assertThat(JsonPath.<Boolean>read(history.body(), "$[0].enabled")).isFalse();
        assertThat(JsonPath.<String>read(history.body(), "$[0].reason")).isEqualTo("Đang điều tra lạm dụng tìm kiếm");
        assertThat(JsonPath.<String>read(history.body(), "$[0].actorEmail")).isEqualTo(TestProperties.ADMIN_EMAIL_VALUE);

        HttpResponse<String> on = put(admin, "RECIPIENT_SEARCH", true, version + 1, "Đã xử lý xong");
        assertThat(on.statusCode()).as(on.body()).isEqualTo(200);
        assertThat(search(caller, other.username().substring(0, 6)).statusCode()).isEqualTo(200);
    }

    @Test
    void reviewersReadButOnlyAdminsSwitchAndUsersSeeNothing() {
        String reviewer = token(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE);
        Account user = newAccount();

        HttpResponse<String> list = Http.send(Http.bearer(Http.get(port, "/v1/admin/feature-flags"), reviewer));
        assertThat(list.statusCode()).as(list.body()).isEqualTo(200);
        assertThat(JsonPath.<List<String>>read(list.body(), "$[*].key"))
                .containsExactly(java.util.Arrays.stream(Feature.values()).map(Feature::name).toArray(String[]::new));
        assertThat(JsonPath.<String>read(list.body(), "$[0].title")).isEqualTo("Đăng ký tài khoản mới");
        assertThat(Http.send(Http.bearer(Http.get(port, "/v1/admin/feature-flags/changes"), reviewer)).statusCode())
                .isEqualTo(200);

        assertProblem(put(reviewer, "QR_SCAN", false, 0, "thử quyền"), 403, "FORBIDDEN");
        assertProblem(put(user.access(), "QR_SCAN", false, 0, "thử quyền"), 403, "FORBIDDEN");
        assertProblem(Http.send(Http.bearer(Http.get(port, "/v1/admin/feature-flags"), user.access())), 403, "FORBIDDEN");
        assertProblem(Http.send(Http.get(port, "/v1/admin/feature-flags")), 401, "UNAUTHORIZED");
        assertThat(flags.isEnabled(Feature.QR_SCAN)).isTrue();
    }

    // ---- AC-6 / EC-1 ----

    @Test
    void twoAdminsSwitchingTheSameVersionAtOnceGiveOneSuccessAndOneConflict() throws Exception {
        String admin = adminToken();
        long version = version(admin, "QR_SCAN");
        int historyBefore = historyCount("QR_SCAN");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> calls = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            calls.add(pool.submit(() -> {
                start.await();
                return put(admin, "QR_SCAN", false, version, "Camera lỗi trên một số máy");
            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<HttpResponse<String>> call : calls) {
            HttpResponse<String> response = call.get();
            statuses.add(response.statusCode());
            if (response.statusCode() == 409) {
                assertProblem(response, 409, "FLAG_VERSION_CONFLICT");
            }
        }
        pool.shutdown();

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(historyCount("QR_SCAN")).isEqualTo(historyBefore + 1);
        assertThat(version(admin, "QR_SCAN")).isEqualTo(version + 1);
        // A stale version later is refused too.
        assertProblem(put(admin, "QR_SCAN", true, version, "bật lại"), 409, "FLAG_VERSION_CONFLICT");
    }

    // ---- EC-7 / EC-10 ----

    @Test
    void unknownKeysBadReasonsAndNoOpSwitchesChangeNothing() {
        String admin = adminToken();
        long version = version(admin, "AVATAR_UPLOAD");
        int historyBefore = historyCount("AVATAR_UPLOAD");

        assertProblem(put(admin, "NOPE", false, 0, "không có flag này"), 404, "FLAG_NOT_FOUND");
        assertProblem(put(admin, "AVATAR_UPLOAD", false, version, "  a "), 400, "FLAG_REASON_INVALID");
        assertProblem(put(admin, "AVATAR_UPLOAD", false, version, "x".repeat(201)), 400, "FLAG_REASON_INVALID");
        assertProblem(Http.send(Http.bearer(Http.postJson(port, "/v1/admin/feature-flags/AVATAR_UPLOAD", "{\"enabled\":false}")
                .PUT(HttpRequest.BodyPublishers.ofString("{\"enabled\":false}")), admin)), 400, "VALIDATION_FAILED");

        HttpResponse<String> same = put(admin, "AVATAR_UPLOAD", true, version, "đã bật sẵn");
        assertThat(same.statusCode()).as(same.body()).isEqualTo(200);
        assertThat(JsonPath.<Integer>read(same.body(), "$.version")).isEqualTo((int) version);

        assertThat(version(admin, "AVATAR_UPLOAD")).isEqualTo(version);
        assertThat(historyCount("AVATAR_UPLOAD")).isEqualTo(historyBefore);
        assertThat(flags.isEnabled(Feature.AVATAR_UPLOAD)).isTrue();
    }

    // ---- rule 1 / AC-2 / AC-3 / EC-4 ----

    @Test
    void registrationOffRefusesSignUpAndCreatesNoAccount() {
        FeatureFlagsTestAccess.set(jdbc, flags, Feature.REGISTRATION, false);
        String email = AuthFlowIT.newEmail();

        HttpResponse<String> refused = register(email, AuthFlowIT.newUsername());

        assertProblem(refused, 403, "FEATURE_DISABLED");
        assertThat(JsonPath.<String>read(refused.body(), "$.feature")).isEqualTo("REGISTRATION");
        assertThat(jdbc.queryForObject("select count(*) from app_user where email = ?", Integer.class, email)).isZero();
        // People who already have an account still log in.
        assertThat(Http.send(Http.postJson(port, "/v1/auth/login",
                AuthFlowIT.login(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE))).statusCode())
                .isEqualTo(200);
    }

    @Test
    void avatarUploadOffRefusesANewPhotoButRemovingStillWorks() throws IOException {
        Account owner = newAccount();
        String png = Base64.getEncoder().encodeToString(png());
        assertThat(putAvatar(owner, png).statusCode()).isEqualTo(200);
        FeatureFlagsTestAccess.set(jdbc, flags, Feature.AVATAR_UPLOAD, false);

        HttpResponse<String> refused = putAvatar(owner, png);

        assertProblem(refused, 403, "FEATURE_DISABLED");
        assertThat(JsonPath.<String>read(refused.body(), "$.feature")).isEqualTo("AVATAR_UPLOAD");
        HttpResponse<String> removed = Http.send(Http.bearer(Http.get(port, "/v1/me/avatar").DELETE(), owner.access()));
        assertThat(removed.statusCode()).as(removed.body()).isEqualTo(204);
    }

    @Test
    void usernameChangeOffStillLetsAnAccountChooseItsFirstName() {
        Account named = newAccount();
        Account unnamed = newAccount();
        jdbc.update("update app_user set username = null where id = ?::uuid", unnamed.id());
        FeatureFlagsTestAccess.set(jdbc, flags, Feature.USERNAME_CHANGE, false);

        HttpResponse<String> change = setUsername(named, AuthFlowIT.newUsername());
        HttpResponse<String> first = setUsername(unnamed, AuthFlowIT.newUsername());

        assertProblem(change, 403, "FEATURE_DISABLED");
        assertThat(JsonPath.<String>read(change.body(), "$.feature")).isEqualTo("USERNAME_CHANGE");
        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
    }

    // ---- rule 7 / EC-9 ----

    @Test
    void theAdminSignsInToTheConsole() {
        HttpResponse<String> login = Http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/auth/web/login"))
                .header("Content-Type", "application/json")
                .header("X-Fraud-Review", "1")
                .POST(HttpRequest.BodyPublishers.ofString(
                        AuthFlowIT.login(TestProperties.ADMIN_EMAIL_VALUE, TestProperties.ADMIN_PASSWORD_VALUE))));

        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(login.body(), "$.user.role")).isEqualTo("ADMIN");
        assertThat(jdbc.queryForObject("select role from app_user where email = ?", String.class,
                TestProperties.ADMIN_EMAIL_VALUE)).isEqualTo("ADMIN");
        // Registration can never produce one.
        HttpResponse<String> registered = Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\""
                + AuthFlowIT.newEmail() + "\",\"password\":\"" + PASSWORD + "\",\"username\":\"" + AuthFlowIT.newUsername()
                + "\",\"role\":\"ADMIN\"}"));
        assertThat(JsonPath.<String>read(registered.body(), "$.user.role")).isEqualTo("USER");
    }

    // ---- helpers ----

    private String adminToken() {
        return token(TestProperties.ADMIN_EMAIL_VALUE, TestProperties.ADMIN_PASSWORD_VALUE);
    }

    private String token(String email, String password) {
        HttpResponse<String> login = Http.send(Http.postJson(port, "/v1/auth/login", AuthFlowIT.login(email, password)));
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        return JsonPath.read(login.body(), "$.accessToken");
    }

    private long version(String token, String key) {
        HttpResponse<String> list = Http.send(Http.bearer(Http.get(port, "/v1/admin/feature-flags"), token));
        assertThat(list.statusCode()).as(list.body()).isEqualTo(200);
        List<Integer> versions = JsonPath.read(list.body(), "$[?(@.key == '" + key + "')].version");
        return versions.get(0);
    }

    private int historyCount(String key) {
        return jdbc.queryForObject("select count(*) from feature_flag_change where flag_key = ?", Integer.class, key);
    }

    private HttpResponse<String> put(String token, String key, boolean enabled, long expectedVersion, String reason) {
        String json = "{\"enabled\":" + enabled + ",\"expectedVersion\":" + expectedVersion + ",\"reason\":\"" + reason + "\"}";
        return Http.send(Http.bearer(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                + "/v1/admin/feature-flags/" + key)).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json)), token));
    }

    private Account newAccount() {
        String username = AuthFlowIT.newUsername();
        HttpResponse<String> response = register(AuthFlowIT.newEmail(), username);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return new Account(JsonPath.read(response.body(), "$.user.id"), JsonPath.read(response.body(), "$.accessToken"),
                username);
    }

    private HttpResponse<String> register(String email, String username) {
        return Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                + "\",\"username\":\"" + username + "\"}"));
    }

    private HttpResponse<String> search(Account caller, String q) {
        return Http.send(Http.bearer(Http.get(port, "/v1/accounts/search?q=" + q), caller.access()));
    }

    private HttpResponse<String> setUsername(Account account, String username) {
        String json = "{\"username\":\"" + username + "\"}";
        return Http.send(Http.bearer(Http.postJson(port, "/v1/me/username", json).PUT(HttpRequest.BodyPublishers.ofString(json)),
                account.access()));
    }

    private HttpResponse<String> putAvatar(Account account, String base64) {
        String json = "{\"imageBase64\":\"" + base64 + "\"}";
        return Http.send(Http.bearer(Http.postJson(port, "/v1/me/avatar", json).PUT(HttpRequest.BodyPublishers.ofString(json)),
                account.access()));
    }

    private static byte[] png() throws IOException {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
