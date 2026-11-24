package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.common.security.Role;
import com.scamintervention.platform.features.auth.schema.UserEntity;
import com.scamintervention.platform.features.auth.schema.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P5 payee directory over real HTTP on PostgreSQL: add by username / account number / QR, list
 * with the recipient's current name, no duplicates, never yourself, at most 50 even under
 * concurrent adds, delete only your own, USER only.
 */
@ApiIntegrationTest
class PayeeIT {

    private static final String PASSWORD = "matkhau2024";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserRepository users;

    record Account(String id, String access, String username, String accountNumber) {
    }

    // ---- AC-5 ----

    @Test
    void addThenListShowsTheRecipientsCurrentNameAndTheNickname() {
        Account owner = newAccount("Chủ");
        Account first = newAccount("Bạn Một");
        Account second = newAccount("Bạn Hai");

        HttpResponse<String> added = add(owner, first.username(), "Mẹ");
        assertThat(added.statusCode()).as(added.body()).isEqualTo(201);
        assertThat(JsonPath.<String>read(added.body(), "$.accountNumber")).isEqualTo(first.accountNumber());
        assertThat(JsonPath.<String>read(added.body(), "$.nickname")).isEqualTo("Mẹ");
        assertThat(add(owner, second.accountNumber(), null).statusCode()).isEqualTo(201);

        HttpResponse<String> list = list(owner);

        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<List<String>>read(list.body(), "$[*].username")).containsExactly(second.username(), first.username());
        assertThat(list.body()).doesNotContain("familiar").doesNotContain("known").doesNotContain("@example.com");

        // Recipient renames themself: the list follows (no stale copy is stored).
        patchName(first, "Tên Đổi");
        assertThat(JsonPath.<List<String>>read(list(owner).body(), "$[?(@.username=='" + first.username() + "')].displayName"))
                .containsExactly("Tên Đổi");
    }

    @Test
    void theQrPayloadAndAtUsernameAddTheSamePerson() {
        Account owner = newAccount("Chủ");
        Account friend = newAccount("Bạn");

        assertThat(add(owner, "frauddetection://pay?account=" + friend.accountNumber(), null).statusCode()).isEqualTo(201);
        assertProblem(add(owner, "@" + friend.username(), null), 409, "PAYEE_EXISTS");
        assertProblem(add(owner, friend.accountNumber(), null), 409, "PAYEE_EXISTS");
        assertThat(jdbc.queryForObject("select count(*) from payee where owner_id = ?::uuid", Integer.class, owner.id())).isOne();
    }

    @Test
    void youCannotSaveYourselfOrSomeoneWhoDoesNotExist() {
        Account owner = newAccount("Chủ");

        assertProblem(add(owner, owner.username(), null), 400, "PAYEE_SELF");
        assertProblem(add(owner, owner.accountNumber(), null), 400, "PAYEE_SELF");
        assertProblem(add(owner, AuthFlowIT.newUsername(), null), 404, "ACCOUNT_NOT_FOUND");
        assertProblem(add(owner, "12345", null), 400, "LOOKUP_QUERY_INVALID");
        HttpResponse<String> badNickname = add(owner, newAccount("X").username(), "   ");
        assertProblem(badNickname, 400, "VALIDATION_FAILED");
        assertThat(JsonPath.<List<String>>read(badNickname.body(), "$.errors[?(@.field=='nickname')].code"))
                .containsExactly("PAYEE_NAME_INVALID");
        assertProblem(post("/v1/payees", owner.access(), "{}"), 400, "VALIDATION_FAILED");
    }

    @Test
    void theFiftyFirstRecipientIsRefused() {
        Account owner = newAccount("Chủ");
        seedPayees(owner, 50);

        assertProblem(add(owner, newAccount("Thừa").username(), null), 409, "PAYEE_LIMIT_REACHED");
        assertThat(jdbc.queryForObject("select count(*) from payee where owner_id = ?::uuid", Integer.class, owner.id()))
                .isEqualTo(50);
    }

    @Test
    void concurrentAddsNeverPassFifty() throws Exception {
        Account owner = newAccount("Chủ");
        seedPayees(owner, 45);
        List<String> candidates = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            candidates.add(newAccount("Ứng viên " + i).username());
        }
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
            for (String candidate : candidates) {
                results.add(pool.submit(() -> {
                    start.await();
                    return add(owner, candidate, null).statusCode();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get(30, TimeUnit.SECONDS));
            }
            assertThat(Collections.frequency(statuses, 201)).isEqualTo(5);
            assertThat(Collections.frequency(statuses, 409)).isEqualTo(5);
        }
        assertThat(jdbc.queryForObject("select count(*) from payee where owner_id = ?::uuid", Integer.class, owner.id()))
                .isEqualTo(50);
    }

    // ---- AC-6 ----

    @Test
    void deleteRemovesOnlyYourOwnRecipient() {
        Account owner = newAccount("Chủ");
        Account other = newAccount("Người khác");
        Account friend = newAccount("Bạn");
        String mine = JsonPath.read(add(owner, friend.username(), null).body(), "$.id");
        String theirs = JsonPath.read(add(other, friend.username(), null).body(), "$.id");

        assertProblem(delete(owner, theirs), 404, "PAYEE_NOT_FOUND");
        assertProblem(delete(owner, UUID.randomUUID().toString()), 404, "PAYEE_NOT_FOUND");
        assertThat(delete(owner, mine).statusCode()).isEqualTo(204);

        assertThat(JsonPath.<List<Object>>read(list(owner).body(), "$")).isEmpty();
        assertThat(JsonPath.<List<String>>read(list(other).body(), "$[*].id")).containsExactly(theirs);
        // Deleted, then saved again: allowed.
        assertThat(add(owner, friend.username(), null).statusCode()).isEqualTo(201);
    }

    @Test
    void theListNeverShowsAnotherUsersRecipients() {
        Account owner = newAccount("Chủ");
        Account other = newAccount("Người khác");
        add(other, newAccount("Bạn của người khác").username(), null);

        assertThat(JsonPath.<List<Object>>read(list(owner).body(), "$")).isEmpty();
    }

    // ---- P5 rule 11 ----

    @Test
    void payeesAreForUsersOnly() {
        HttpResponse<String> login = Http.send(Http.postJson(port, "/v1/auth/login",
                AuthFlowIT.login(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE)));
        String reviewer = JsonPath.read(login.body(), "$.accessToken");

        assertProblem(Http.send(Http.bearer(Http.get(port, "/v1/payees"), reviewer)), 403, "FORBIDDEN");
        assertProblem(post("/v1/payees", reviewer, "{\"recipient\":\"someone\"}"), 403, "FORBIDDEN");
        assertProblem(Http.send(Http.get(port, "/v1/payees")), 401, "UNAUTHORIZED");
    }

    @Test
    void theDatabaseRefusesSelfAndDuplicateRows() {
        Account owner = newAccount("Chủ");
        Account friend = newAccount("Bạn");
        String insert = "insert into payee (id, owner_id, recipient_id, created_at) values (?, ?::uuid, ?::uuid, now())";

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), owner.id(), owner.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        jdbc.update(insert, UUID.randomUUID(), owner.id(), friend.id());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), owner.id(), friend.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    // ---- helpers ----

    /** Inserts {@code count} payees pointing at freshly seeded users (bypasses the per-user add limit). */
    private void seedPayees(Account owner, int count) {
        for (int i = 0; i < count; i++) {
            UserEntity recipient = users.save(UserEntity.withPassword(AuthFlowIT.newEmail(), AuthFlowIT.newUsername(),
                    AuthFlowIT.newAccountNumber(), "x", "Seeded " + i, Role.USER, 0, Instant.now()));
            jdbc.update("insert into payee (id, owner_id, recipient_id, created_at) values (?, ?::uuid, ?, now())",
                    UUID.randomUUID(), owner.id(), recipient.getId());
        }
    }

    private Account newAccount(String displayName) {
        String username = AuthFlowIT.newUsername();
        HttpResponse<String> response = Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\""
                + AuthFlowIT.newEmail() + "\",\"password\":\"" + PASSWORD + "\",\"displayName\":\"" + displayName
                + "\",\"username\":\"" + username + "\"}"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return new Account(JsonPath.read(response.body(), "$.user.id"), JsonPath.read(response.body(), "$.accessToken"),
                username, JsonPath.read(response.body(), "$.user.accountNumber"));
    }

    private HttpResponse<String> add(Account owner, String recipient, String nickname) {
        String body = "{\"recipient\":\"" + recipient + "\"" + (nickname == null ? "" : ",\"nickname\":\"" + nickname + "\"") + "}";
        return post("/v1/payees", owner.access(), body);
    }

    private HttpResponse<String> post(String path, String access, String json) {
        return Http.send(Http.authedPostJson(port, access, path, json));
    }

    private HttpResponse<String> list(Account owner) {
        return Http.send(Http.bearer(Http.get(port, "/v1/payees"), owner.access()));
    }

    private HttpResponse<String> delete(Account owner, String id) {
        return Http.send(Http.bearer(Http.get(port, "/v1/payees/" + id).DELETE(), owner.access()));
    }

    private void patchName(Account account, String name) {
        String json = "{\"displayName\":\"" + name + "\"}";
        HttpResponse<String> response = Http.send(Http.bearer(Http.postJson(port, "/v1/me", json)
                .method("PATCH", java.net.http.HttpRequest.BodyPublishers.ofString(json)), account.access()));
        assertThat(response.statusCode()).isEqualTo(200);
    }
}
