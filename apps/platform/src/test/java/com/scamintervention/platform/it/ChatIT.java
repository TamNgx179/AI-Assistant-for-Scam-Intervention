package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.features.ai.ScriptedAiConfig;
import com.scamintervention.platform.features.ai.grpc.v1.AnalyzeConversationRequest;
import com.scamintervention.platform.features.ai.grpc.v1.ChatRole;
import com.scamintervention.platform.features.ai.grpc.v1.RiskLevel;

/** P18 chat: real HTTP, PostgreSQL, Redis and RabbitMQ; the AI is the scripted in-process gRPC service. */
@ApiIntegrationTest
@Import(ScriptedAiConfig.class)
@TestPropertySource(properties = {
    "app.chat.analysis-debounce=300ms",
    "app.chat.messages-per-minute=200",
    "app.transfer.create-per-user=20",
    "app.ai.circuit-breaker.sliding-window-size=1000"
})
class ChatIT {

    static final String CALM = TransferIT.CALM;

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    record User(String id, String access, String accountNumber, String username) {
    }

    @BeforeEach
    void calmAi() {
        ScriptedAiConfig.SERVICE.mode = ScriptedAiConfig.Mode.LOW;
        ScriptedAiConfig.SERVICE.chatLevel = RiskLevel.RISK_LEVEL_LOW;
        ScriptedAiConfig.SERVICE.chatFails = false;
    }

    // ---- AC-1: one conversation per pair, even when both start at once ----

    @Test
    void bothSidesStartingAtOnceShareOneConversation() throws Exception {
        User a = newUser();
        User b = newUser();
        List<HttpResponse<String>> started = parallel(List.of(
                () -> start(a, b.username()), () -> start(b, a.accountNumber()),
                () -> start(a, "@" + b.username()), () -> start(b, a.accountNumber())));
        String id = JsonPath.read(started.get(0).body(), "$.id");
        for (HttpResponse<String> response : started) {
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            assertThat(JsonPath.<String>read(response.body(), "$.id")).isEqualTo(id);
        }
        assertThat(jdbc.queryForObject("select count(*) from conversation where id = ?::uuid", Integer.class, id)).isOne();
        HttpResponse<String> list = get(b, "/v1/conversations");
        assertThat(JsonPath.<List<String>>read(list.body(), "$.items[*].id")).contains(id);
        assertThat(JsonPath.<List<String>>read(list.body(), "$.items[?(@.id == '" + id + "')].peer.username"))
                .containsExactly(a.username());
    }

    // ---- AC-2: idempotent send, order, unread, read marks, content-free push ----

    @Test
    void aRetriedMessageIsStoredOnceAndTheReaderGetsUnreadAndAPushWithoutContent() {
        User a = newUser();
        User b = newUser();
        String id = conversation(a, b);
        UUID client = UUID.randomUUID();
        HttpResponse<String> first = send(a, id, client, "Chào bạn, tối nay rảnh không?");
        HttpResponse<String> retry = send(a, id, client, "Chào bạn, tối nay rảnh không?");
        assertThat(first.statusCode()).as(first.body()).isEqualTo(201);
        assertThat(retry.statusCode()).as(retry.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(retry.body(), "$.id")).isEqualTo(JsonPath.<String>read(first.body(), "$.id"));
        assertThat(send(a, id, UUID.randomUUID(), "Tin thứ hai").statusCode()).isEqualTo(201);

        assertThat(jdbc.queryForObject("select count(*) from chat_message where conversation_id = ?::uuid", Integer.class, id))
                .isEqualTo(2);
        HttpResponse<String> page = get(b, "/v1/conversations/" + id + "/messages");
        assertThat(JsonPath.<List<Integer>>read(page.body(), "$.items[*].seq")).containsExactly(1, 2);
        assertThat(JsonPath.<List<Boolean>>read(page.body(), "$.items[*].fromMe")).containsExactly(false, false);
        assertThat(JsonPath.<Integer>read(get(b, "/v1/conversations/" + id).body(), "$.unread")).isEqualTo(2);
        assertThat(JsonPath.<Integer>read(get(a, "/v1/conversations/" + id).body(), "$.unread")).isZero();

        List<String> pushes = jdbc.queryForList("""
                select payload::text from outbox_event where payload->>'type' = 'CHAT_MESSAGE' and payload->>'userId' = ?""",
                String.class, b.id());
        assertThat(pushes).hasSize(2);
        assertThat(pushes).allSatisfy(payload -> {
            assertThat(payload).contains("\"conversationId\": \"" + id + "\"");
            assertThat(payload).doesNotContain("Chào bạn").doesNotContain("Tin thứ hai");
        });

        // Read marks: never beyond the last message, never backwards.
        assertThat(put(b, "/v1/conversations/" + id + "/read", "{\"seq\":99}").statusCode()).isEqualTo(204);
        assertThat(JsonPath.<Integer>read(get(b, "/v1/conversations/" + id).body(), "$.myReadSeq")).isEqualTo(2);
        put(b, "/v1/conversations/" + id + "/read", "{\"seq\":1}");
        assertThat(JsonPath.<Integer>read(get(b, "/v1/conversations/" + id).body(), "$.unread")).isZero();
        assertThat(JsonPath.<Integer>read(get(a, "/v1/conversations/" + id + "/messages").body(), "$.peerReadSeq")).isEqualTo(2);
        HttpResponse<String> newer = get(b, "/v1/conversations/" + id + "/messages?after=1");
        assertThat(JsonPath.<List<Integer>>read(newer.body(), "$.items[*].seq")).containsExactly(2);
    }

    // ---- AC-3: strangers see nothing ----

    @Test
    void someoneOutsideTheConversationGetsNotFoundEverywhere() throws IOException {
        User a = newUser();
        User b = newUser();
        User stranger = newUser();
        String id = conversation(a, b);
        String image = JsonPath.read(sendImage(a, id, jpeg(200, 100, null)).body(), "$.id");
        assertProblem(get(stranger, "/v1/conversations/" + id), 404, "CONVERSATION_NOT_FOUND");
        assertProblem(get(stranger, "/v1/conversations/" + id + "/messages"), 404, "CONVERSATION_NOT_FOUND");
        assertProblem(send(stranger, id, UUID.randomUUID(), "xin chào"), 404, "CONVERSATION_NOT_FOUND");
        assertProblem(get(stranger, "/v1/chat/images/" + image), 404, "CONVERSATION_NOT_FOUND");
        assertProblem(post(stranger, "/v1/conversations/" + id + "/report", "{\"reason\":\"spam spam\"}"), 404, "CONVERSATION_NOT_FOUND");
        assertProblem(post(stranger, "/v1/conversations/" + id + "/block", "{}"), 404, "CONVERSATION_NOT_FOUND");
        assertThat(Http.send(Http.get(port, "/v1/conversations")).statusCode()).isEqualTo(401);
    }

    // ---- AC-4: images are re-encoded, resized, stripped of metadata ----

    @Test
    void anImageIsReencodedWithoutItsMetadataAndOnlyMembersCanFetchIt() throws IOException {
        User a = newUser();
        User b = newUser();
        String id = conversation(a, b);
        byte[] upload = jpeg(3000, 1000, "GPS-SECRET-10.7769N-106.7009E");
        assertThat(new String(upload, StandardCharsets.ISO_8859_1)).contains("Exif").contains("GPS-SECRET");
        HttpResponse<String> sent = sendImage(a, id, upload);
        assertThat(sent.statusCode()).as(sent.body()).isEqualTo(201);
        assertThat(JsonPath.<Integer>read(sent.body(), "$.width")).isEqualTo(1280);
        assertThat(JsonPath.<Integer>read(sent.body(), "$.height")).isEqualTo(427);
        HttpResponse<byte[]> picture = getBytes(b, JsonPath.read(sent.body(), "$.imageUrl"));
        assertThat(picture.statusCode()).isEqualTo(200);
        assertThat(picture.headers().firstValue("Content-Type").orElse("")).startsWith("image/jpeg");
        String stored = new String(picture.body(), StandardCharsets.ISO_8859_1);
        assertThat(stored).doesNotContain("GPS-SECRET").doesNotContain("Exif");
        assertThat(ImageIO.read(new java.io.ByteArrayInputStream(picture.body())).getWidth()).isEqualTo(1280);
        assertThat(JsonPath.<String>read(get(b, "/v1/conversations/" + id).body(), "$.lastMessage.preview")).isEqualTo("[Ảnh]");

        // EC-1: not a picture, broken base64, empty or too long text, unknown kind.
        assertProblem(post(a, "/v1/conversations/" + id + "/messages", "{\"clientMessageId\":\"" + UUID.randomUUID()
                + "\",\"kind\":\"IMAGE\",\"imageBase64\":\"" + Base64.getEncoder().encodeToString("hello".getBytes()) + "\"}"),
                400, "CHAT_IMAGE_INVALID");
        assertProblem(post(a, "/v1/conversations/" + id + "/messages", "{\"clientMessageId\":\"" + UUID.randomUUID()
                + "\",\"kind\":\"IMAGE\",\"imageBase64\":\"%%%\"}"), 400, "CHAT_IMAGE_INVALID");
        assertProblem(send(a, id, UUID.randomUUID(), "   "), 400, "CHAT_TEXT_INVALID");
        assertProblem(send(a, id, UUID.randomUUID(), "x".repeat(1001)), 400, "CHAT_TEXT_INVALID");
        assertProblem(post(a, "/v1/conversations/" + id + "/messages", "{\"clientMessageId\":\"" + UUID.randomUUID()
                + "\",\"kind\":\"VIDEO\",\"text\":\"a\"}"), 400, "CHAT_KIND_INVALID");
    }

    // ---- AC-5: transfers between the pair, with history visibility ----

    @Test
    void transfersBetweenThePairFollowHistoryVisibility() {
        User a = newUser();
        User b = newUser();
        User c = newUser();
        conversation(a, b);
        assertThat(status(transfer(a, b.username(), 200_000, CALM))).isEqualTo("RELEASED");
        assertThat(status(transfer(c, a.username(), 150_000, CALM))).isEqualTo("RELEASED");
        HttpResponse<String> forA = get(a, "/v1/transfers?peer=" + b.accountNumber());
        assertThat(JsonPath.<List<Integer>>read(forA.body(), "$.items[*].amountMinor")).containsExactly(200_000);
        HttpResponse<String> forB = get(b, "/v1/transfers?peer=" + a.username());
        assertThat(JsonPath.<List<String>>read(forB.body(), "$.items[*].direction")).containsExactly("IN");
        assertThat(JsonPath.<List<Object>>read(get(c, "/v1/transfers?peer=" + b.accountNumber()).body(), "$.items")).isEmpty();
        assertProblem(get(a, "/v1/transfers?peer=x"), 400, "LOOKUP_QUERY_INVALID");
    }

    // ---- AC-6 / AC-7 / EC-2 / EC-8: consent-gated, masked analysis ----

    @Test
    void scanningNeedsBothMembersAndSendsOnlyMaskedTextOncePerMember() throws Exception {
        User a = newUser();
        User b = newUser();
        String id = conversation(a, b);
        noticeAndScan(a, true);
        int before = ScriptedAiConfig.SERVICE.analyzeCalls.get();
        send(b, id, UUID.randomUUID(), "Anh ơi gửi em mã OTP với");
        Thread.sleep(1200);
        assertThat(ScriptedAiConfig.SERVICE.analyzeCalls.get()).as("B has not seen the notice").isEqualTo(before);

        noticeAndScan(b, true);
        ScriptedAiConfig.SERVICE.chatLevel = RiskLevel.RISK_LEVEL_HIGH;
        ScriptedAiConfig.SERVICE.analyzeRequests.clear();
        send(b, id, UUID.randomUUID(), "Chuyển gấp vào 1234 5678 90 hoặc mail lan.anh@example.com, xem https://evil.example/pay?x=1");
        send(b, id, UUID.randomUUID(), "Nhanh lên nhé");
        awaitCalls(before + 2);
        Thread.sleep(800);
        assertThat(ScriptedAiConfig.SERVICE.analyzeCalls.get()).as("the burst is read once, one call per member")
                .isEqualTo(before + 2);
        for (AnalyzeConversationRequest request : ScriptedAiConfig.SERVICE.analyzeRequests) {
            String text = request.toString();
            assertThat(text).doesNotContain("1234 5678 90").doesNotContain("lan.anh@example.com").doesNotContain("/pay?x=1")
                    .doesNotContain(a.id()).doesNotContain(b.id()).doesNotContain(id);
            assertThat(text).contains("[SO]").contains("[EMAIL]").contains("[LINK evil.example]");
            assertThat(request.getLinesList()).allSatisfy(line -> assertThat(line.getRole()).isNotEqualTo(ChatRole.CHAT_ROLE_UNSPECIFIED));
        }
        assertThat(ScriptedAiConfig.SERVICE.analyzeRequests.stream().flatMap(r -> r.getLinesList().stream())
                .map(l -> l.getRole()).distinct().toList()).contains(ChatRole.CHAT_ROLE_SELF, ChatRole.CHAT_ROLE_OTHER);
        assertThat(JsonPath.<String>read(get(a, "/v1/conversations/" + id).body(), "$.risk")).isEqualTo("HIGH");

        // EC-2: a failing AI stores nothing new and sending still works.
        ScriptedAiConfig.SERVICE.chatFails = true;
        ScriptedAiConfig.SERVICE.chatLevel = RiskLevel.RISK_LEVEL_LOW;
        int failingFrom = ScriptedAiConfig.SERVICE.analyzeCalls.get();
        assertThat(send(b, id, UUID.randomUUID(), "Thôi bỏ qua").statusCode()).isEqualTo(201);
        awaitCalls(failingFrom + 2);
        assertThat(JsonPath.<String>read(get(a, "/v1/conversations/" + id).body(), "$.risk")).isEqualTo("HIGH");
        ScriptedAiConfig.SERVICE.chatFails = false;

        // AC-7: one member switching off stops every call for the conversation.
        assertThat(put(a, "/v1/me/chat-scan", "{\"enabled\":false}").statusCode()).isEqualTo(200);
        int off = ScriptedAiConfig.SERVICE.analyzeCalls.get();
        send(b, id, UUID.randomUUID(), "Gửi OTP đi");
        Thread.sleep(1200);
        assertThat(ScriptedAiConfig.SERVICE.analyzeCalls.get()).isEqualTo(off);
        assertThat(JsonPath.<Boolean>read(get(a, "/v1/me/chat-scan").body(), "$.enabled")).isFalse();
    }

    // ---- AC-8: chat risk holds the next transfer to that peer ----

    @Test
    void aHighChatRiskHoldsTheNextTransferToThatPeerOnly() {
        User a = newUser();
        User b = newUser();
        User c = newUser();
        String id = conversation(a, b);
        assertThat(status(transfer(a, b.username(), 100_000, CALM))).isEqualTo("RELEASED");
        jdbc.update("insert into chat_risk values (?::uuid, ?::uuid, 'HIGH', 1, now())", id, a.id());
        HttpResponse<String> held = transfer(a, b.username(), 100_000, CALM);
        assertThat(status(held)).isEqualTo("HELD");
        assertThat(jdbc.queryForObject("select hold_reason from transfer where id = ?::uuid", String.class,
                JsonPath.<String>read(held.body(), "$.id"))).isEqualTo("CHAT_RISK");
        assertThat(jdbc.queryForObject("select lane from transfer where id = ?::uuid", String.class,
                JsonPath.<String>read(held.body(), "$.id"))).isEqualTo("RED");
        // The risk is for A only, and only toward B.
        assertThat(status(transfer(b, a.username(), 100_000, CALM))).isEqualTo("RELEASED");
        assertThat(status(transfer(a, c.username(), 100_000, CALM))).isEqualTo("RELEASED");
        // An old MEDIUM no longer counts.
        jdbc.update("update chat_risk set level = 'MEDIUM', analyzed_at = now() - interval '2 days' where conversation_id = ?::uuid", id);
        assertThat(status(transfer(a, b.username(), 100_000, CALM))).isEqualTo("RELEASED");
    }

    // ---- AC-9: block and report ----

    @Test
    void blockingStopsSendingAndPushesAndAReportIsStored() {
        User a = newUser();
        User b = newUser();
        String id = conversation(a, b);
        String message = JsonPath.read(send(b, id, UUID.randomUUID(), "Tặng bạn phần quà, bấm link").body(), "$.id");
        HttpResponse<String> blocked = post(a, "/v1/conversations/" + id + "/block", "{}");
        assertThat(JsonPath.<Boolean>read(blocked.body(), "$.blockedByMe")).isTrue();
        assertThat(JsonPath.<Boolean>read(blocked.body(), "$.canSend")).isFalse();
        int pushes = pushCount(a);
        assertProblem(send(b, id, UUID.randomUUID(), "Sao không trả lời?"), 403, "CHAT_BLOCKED");
        assertProblem(send(a, id, UUID.randomUUID(), "Đừng nhắn nữa"), 403, "CHAT_BLOCKED");
        assertThat(pushCount(a)).isEqualTo(pushes);

        assertThat(post(a, "/v1/conversations/" + id + "/report", "{\"reason\":\"Gửi link lạ\",\"messageId\":\"" + message + "\"}")
                .statusCode()).isEqualTo(204);
        assertThat(jdbc.queryForObject("select count(*) from chat_report where reporter_id = ?::uuid and reported_id = ?::uuid "
                + "and message_id = ?::uuid", Integer.class, a.id(), b.id(), message)).isOne();
        assertProblem(post(a, "/v1/conversations/" + id + "/report", "{\"reason\":\"abc\",\"messageId\":\"" + UUID.randomUUID() + "\"}"),
                400, "CHAT_MESSAGE_INVALID");

        HttpResponse<String> unblocked = Http.send(Http.bearer(HttpRequest.newBuilder(URI.create(base() + "/v1/conversations/" + id
                + "/block")).DELETE(), a.access()));
        assertThat(JsonPath.<Boolean>read(unblocked.body(), "$.canSend")).isTrue();
        assertThat(send(b, id, UUID.randomUUID(), "Xin lỗi").statusCode()).isEqualTo(201);
    }

    // ---- AC-10: a deleted peer leaves the history readable but closed ----

    @Test
    void aDeletedPeerKeepsTheHistoryButNothingCanBeSent() {
        User a = newUser();
        User b = newUser();
        String id = conversation(a, b);
        send(b, id, UUID.randomUUID(), "Tạm biệt");
        assertThat(Http.send(Http.authedPostJson(port, b.access(), "/v1/me/deletion", "{\"password\":\"matkhau2024\"}"))
                .statusCode()).isEqualTo(204);
        HttpResponse<String> view = get(a, "/v1/conversations/" + id);
        assertThat(JsonPath.<Boolean>read(view.body(), "$.peer.deleted")).isTrue();
        assertThat(JsonPath.<Boolean>read(view.body(), "$.canSend")).isFalse();
        assertThat(JsonPath.<List<String>>read(get(a, "/v1/conversations/" + id + "/messages").body(), "$.items[*].text"))
                .containsExactly("Tạm biệt");
        assertProblem(send(a, id, UUID.randomUUID(), "Còn đó không?"), 409, "CHAT_PEER_GONE");
    }

    // ---- EC-7 and EC-5 ----

    @Test
    void startingAChatWithYourselfOrNobodyIsRefusedAndTheFlagSwitchesChatOff() {
        User a = newUser();
        User b = newUser();
        assertProblem(start(a, a.username()), 400, "CHAT_SELF");
        assertProblem(start(a, "9999999999"), 404, "ACCOUNT_NOT_FOUND");
        assertProblem(start(a, "!!"), 400, "LOOKUP_QUERY_INVALID");

        String admin = JsonPath.read(Http.send(Http.postJson(port, "/v1/auth/login",
                AuthFlowIT.login(TestProperties.ADMIN_EMAIL_VALUE, TestProperties.ADMIN_PASSWORD_VALUE))).body(), "$.accessToken");
        flag(admin, "CHAT", false);
        try {
            assertProblem(start(a, b.username()), 403, "FEATURE_DISABLED");
        } finally {
            flag(admin, "CHAT", true);
        }
        assertThat(start(a, b.username()).statusCode()).isEqualTo(200);
    }

    // ---- helpers ----

    void flag(String admin, String key, boolean enabled) {
        HttpResponse<String> list = Http.send(Http.bearer(Http.get(port, "/v1/admin/feature-flags"), admin));
        List<Integer> versions = JsonPath.read(list.body(), "$[?(@.key == '" + key + "')].version");
        String json = "{\"enabled\":" + enabled + ",\"expectedVersion\":" + versions.get(0) + ",\"reason\":\"chat test\"}";
        HttpResponse<String> changed = Http.send(Http.bearer(HttpRequest.newBuilder(URI.create(base() + "/v1/admin/feature-flags/" + key))
                .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(json)), admin));
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
    }

    void noticeAndScan(User user, boolean enabled) {
        assertThat(post(user, "/v1/me/chat-scan/notice", "{}").statusCode()).isEqualTo(200);
        assertThat(put(user, "/v1/me/chat-scan", "{\"enabled\":" + enabled + "}").statusCode()).isEqualTo(200);
    }

    void awaitCalls(int atLeast) throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (ScriptedAiConfig.SERVICE.analyzeCalls.get() < atLeast && System.nanoTime() < until) {
            Thread.sleep(50);
        }
        assertThat(ScriptedAiConfig.SERVICE.analyzeCalls.get()).isGreaterThanOrEqualTo(atLeast);
        Thread.sleep(300); // let the stored result commit
    }

    int pushCount(User user) {
        return jdbc.queryForObject("select count(*) from outbox_event where payload->>'type' = 'CHAT_MESSAGE' and payload->>'userId' = ?",
                Integer.class, user.id());
    }

    String conversation(User a, User b) {
        HttpResponse<String> response = start(a, b.username());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JsonPath.read(response.body(), "$.id");
    }

    HttpResponse<String> start(User user, String recipient) {
        return post(user, "/v1/conversations", "{\"recipient\":\"" + recipient + "\"}");
    }

    HttpResponse<String> send(User user, String id, UUID client, String text) {
        String quoted = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        return post(user, "/v1/conversations/" + id + "/messages", "{\"clientMessageId\":\"" + client
                + "\",\"kind\":\"TEXT\",\"text\":" + quoted + "}");
    }

    HttpResponse<String> sendImage(User user, String id, byte[] picture) {
        return post(user, "/v1/conversations/" + id + "/messages", "{\"clientMessageId\":\"" + UUID.randomUUID()
                + "\",\"kind\":\"IMAGE\",\"imageBase64\":\"" + Base64.getEncoder().encodeToString(picture) + "\"}");
    }

    HttpResponse<String> transfer(User sender, String recipient, long amount, String signals) {
        return Http.send(Http.bearer(Http.postJson(port, "/v1/transfers", TransferIT.body(recipient, amount, signals, null)),
                sender.access()).header("Idempotency-Key", UUID.randomUUID().toString()));
    }

    static String status(HttpResponse<String> response) {
        return TransferIT.status(response);
    }

    HttpResponse<String> get(User user, String path) {
        return Http.send(Http.bearer(Http.get(port, path), user.access()));
    }

    HttpResponse<byte[]> getBytes(User user, String path) {
        try {
            return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(base() + path))
                    .header("Authorization", "Bearer " + user.access()).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    HttpResponse<String> post(User user, String path, String body) {
        return Http.send(Http.bearer(Http.postJson(port, path, body), user.access()));
    }

    HttpResponse<String> put(User user, String path, String body) {
        return Http.send(Http.bearer(Http.postJson(port, path, body).method("PUT", HttpRequest.BodyPublishers.ofString(body)),
                user.access()));
    }

    String base() {
        return "http://127.0.0.1:" + port;
    }

    User newUser() {
        String username = AuthFlowIT.newUsername();
        HttpResponse<String> response = Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\"" + AuthFlowIT.newEmail()
                + "\",\"password\":\"matkhau2024\",\"username\":\"" + username + "\"}"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        TransferIT.setPin(port, JsonPath.read(response.body(), "$.accessToken"));
        return new User(JsonPath.read(response.body(), "$.user.id"), JsonPath.read(response.body(), "$.accessToken"),
                JsonPath.read(response.body(), "$.user.accountNumber"), username);
    }

    static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo(code);
    }

    /** A JPEG of the given size; with {@code exifText}, an APP1 "Exif" segment carrying it right after SOI. */
    static byte[] jpeg(int width, int height, String exifText) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(new Color(31, 94, 255));
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", out);
        byte[] plain = out.toByteArray();
        if (exifText == null) {
            return plain;
        }
        byte[] payload = ("Exif\0\0" + exifText).getBytes(StandardCharsets.ISO_8859_1);
        int length = payload.length + 2;
        ByteArrayOutputStream withExif = new ByteArrayOutputStream();
        withExif.write(plain, 0, 2);
        withExif.write(0xFF);
        withExif.write(0xE1);
        withExif.write((length >> 8) & 0xFF);
        withExif.write(length & 0xFF);
        withExif.write(payload);
        withExif.write(plain, 2, plain.length - 2);
        return withExif.toByteArray();
    }

    static List<HttpResponse<String>> parallel(List<Callable<HttpResponse<String>>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<HttpResponse<String>>> futures = calls.stream().map(call -> pool.submit(() -> {
                go.await();
                return call.call();
            })).toList();
            go.countDown();
            List<HttpResponse<String>> out = new java.util.ArrayList<>();
            for (Future<HttpResponse<String>> future : futures) {
                out.add(future.get());
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }
}
