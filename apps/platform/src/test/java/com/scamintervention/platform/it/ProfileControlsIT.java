package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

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
 * P9 over real HTTP on PostgreSQL and Redis: username availability and controlled changes with
 * holds, recipient search while typing, avatars, password change and account deletion.
 */
@ApiIntegrationTest
class ProfileControlsIT {

    private static final String PASSWORD = "matkhau2024";
    private static final HttpClient BINARY = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserRepository users;

    @Autowired
    JwtService jwt;

    record Account(String id, String access, String refresh, String username, String accountNumber, String email) {
    }

    // ---- rule 2: availability (AC-1) ----

    @Test
    void availabilityTellsFreeTakenInvalidAndReservedNamesWithoutAToken() {
        Account taken = newAccount();

        assertAvailability(taken.username(), false, "TAKEN");
        assertAvailability(taken.username().toUpperCase(java.util.Locale.ROOT), false, "TAKEN");
        assertAvailability(AuthFlowIT.newUsername(), true, null);
        assertAvailability("ab", false, "INVALID");
        assertAvailability("Có Dấu", false, "INVALID");
        assertAvailability("admin", false, "RESERVED");
        assertAvailability("secureshark", false, "RESERVED");
        assertAvailability("", false, "INVALID");
    }

    // ---- rule 3 / EC-2 / EC-3 ----

    @Test
    void aUsernameChangesOncePer30DaysAndTheOldNameIsHeldForItsOwnerOnly() {
        Account owner = newAccount();
        String original = owner.username();
        String renamed = AuthFlowIT.newUsername();

        HttpResponse<String> changed = setUsername(owner, renamed);

        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(changed.body(), "$.username")).isEqualTo(renamed);
        assertThat(Instant.parse(JsonPath.read(changed.body(), "$.usernameChangeAvailableAt")))
                .isAfter(Instant.now().plus(java.time.Duration.ofDays(29)));
        // Same account number and QR: only the name moved.
        assertThat(JsonPath.<String>read(changed.body(), "$.accountNumber")).isEqualTo(owner.accountNumber());

        // EC-2: a second change inside 30 days is refused and changes nothing.
        assertProblem(setUsername(owner, AuthFlowIT.newUsername()), 409, "USERNAME_CHANGE_TOO_SOON");
        assertProblem(setUsername(owner, renamed), 400, "USERNAME_UNCHANGED");

        // EC-3: nobody else can take the old name, by sign-up or by a change.
        assertAvailability(original, false, "TAKEN");
        assertProblem(register(AuthFlowIT.newEmail(), original), 409, "USERNAME_TAKEN");
        assertProblem(setUsername(newAccount(), original), 409, "USERNAME_TAKEN");

        // ... but its previous owner may take it back once the cooldown is over.
        jdbc.update("update app_user set username_changed_at = now() - interval '31 days' where id = ?::uuid", owner.id());
        HttpResponse<String> back = setUsername(owner, original);
        assertThat(back.statusCode()).as(back.body()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select count(*) from username_hold where username = ?", Integer.class, original))
                .isZero();
        assertThat(jdbc.queryForObject("select user_id::text from username_hold where username = ?", String.class, renamed))
                .isEqualTo(owner.id());
    }

    @Test
    void anExpiredHoldFreesTheName() {
        Account owner = newAccount();
        String original = owner.username();
        setUsername(owner, AuthFlowIT.newUsername());
        jdbc.update("update username_hold set released_at = now() - interval '1 minute' where username = ?", original);

        assertAvailability(original, true, null);
        assertThat(register(AuthFlowIT.newEmail(), original).statusCode()).isEqualTo(201);
    }

    // ---- rule 4 (AC-2) / EC-4 / EC-5 / EC-14 ----

    @Test
    void searchFindsUsernamesContainingTheTextAndAccountNumbersStartingWithTheDigits() {
        String marker = "zq" + Long.toString(System.nanoTime(), 36).substring(4);
        Account exact = newAccount(marker);
        Account prefix = newAccount(marker + "_two");
        Account inside = newAccount("a" + marker + "x");
        Account caller = newAccount();

        HttpResponse<String> byName = search(caller, marker.toUpperCase(java.util.Locale.ROOT));

        assertThat(byName.statusCode()).as(byName.body()).isEqualTo(200);
        assertThat(JsonPath.<List<String>>read(byName.body(), "$[*].username"))
                .containsExactly(exact.username(), prefix.username(), inside.username());
        assertThat(JsonPath.<List<String>>read(byName.body(), "$[*].accountNumber"))
                .containsExactly(exact.accountNumber(), prefix.accountNumber(), inside.accountNumber());
        assertThat(byName.body()).doesNotContain("@example.com").doesNotContain("balance").doesNotContain("\"id\"");
        assertThat(JsonPath.<List<String>>read(search(caller, "@" + marker).body(), "$[*].username")).hasSize(3);

        HttpResponse<String> byNumber = search(caller, exact.accountNumber().substring(0, 7));
        assertThat(JsonPath.<List<String>>read(byNumber.body(), "$[*].accountNumber")).contains(exact.accountNumber());
        assertThat(JsonPath.<List<String>>read(byNumber.body(), "$[*].accountNumber"))
                .allSatisfy(n -> assertThat(n).startsWith(exact.accountNumber().substring(0, 7)));
    }

    @Test
    void searchExcludesTheCallerTreatsWildcardsAsTextAndNeedsTwoCharacters() {
        String marker = "zw" + Long.toString(System.nanoTime(), 36).substring(4);
        Account me = newAccount(marker + "_me");
        newAccount(marker + "_other");

        assertThat(JsonPath.<List<String>>read(search(me, marker).body(), "$[*].username")).containsExactly(marker + "_other");
        assertThat(JsonPath.<List<Object>>read(search(me, me.accountNumber()).body(), "$")).isEmpty();
        // EC-4: '%' and '_' are not wildcards.
        assertThat(JsonPath.<List<Object>>read(search(me, "%%").body(), "$")).isEmpty();
        assertThat(JsonPath.<List<String>>read(search(me, "__").body(), "$[*].username"))
                .allSatisfy(name -> assertThat(name).contains("__"));
        // EC-5: one character returns nothing; results are capped at 10.
        assertThat(JsonPath.<List<Object>>read(search(me, "u").body(), "$")).isEmpty();
        assertThat(JsonPath.<List<Object>>read(search(me, "u1").body(), "$").size()).isLessThanOrEqualTo(10);
    }

    @Test
    void reviewersCannotSearchOrDeleteThroughTheWalletRoutes() {
        HttpResponse<String> login = Http.send(Http.postJson(port, "/v1/auth/login",
                AuthFlowIT.login(TestProperties.REVIEWER_EMAIL_VALUE, TestProperties.REVIEWER_PASSWORD_VALUE)));
        String reviewer = JsonPath.read(login.body(), "$.accessToken");

        assertProblem(Http.send(Http.bearer(Http.get(port, "/v1/accounts/search?q=ab"), reviewer)), 403, "FORBIDDEN");
        assertProblem(Http.send(Http.authedPostJson(port, reviewer, "/v1/me/deletion", "{\"password\":\"x\"}")),
                403, "FORBIDDEN");
    }

    // ---- rule 5 (AC-4) / EC-6 / EC-7 ----

    @Test
    void anAvatarIsReEncodedTo256SquareWithoutMetadataAndServedWithAnEtag() throws Exception {
        Account owner = newAccount();
        byte[] withExif = jpegWithExif(900, 600);
        assertThat(new String(withExif, StandardCharsets.ISO_8859_1)).contains("GPS-SECRET");

        HttpResponse<String> set = putAvatar(owner, Base64.getEncoder().encodeToString(withExif));

        assertThat(set.statusCode()).as(set.body()).isEqualTo(200);
        String url = JsonPath.read(set.body(), "$.avatarUrl");
        assertThat(url).matches("/v1/accounts/" + owner.accountNumber() + "/avatar\\?v=\\d+");

        Account viewer = newAccount();
        HttpResponse<byte[]> image = getBytes(url, viewer.access(), null);
        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(image.headers().firstValue("Content-Type")).hasValue("image/jpeg");
        assertThat(image.headers().firstValue("Cache-Control").orElseThrow()).contains("private").contains("max-age=86400");
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(image.body()));
        assertThat(decoded.getWidth()).isEqualTo(256);
        assertThat(decoded.getHeight()).isEqualTo(256);
        String raw = new String(image.body(), StandardCharsets.ISO_8859_1);
        assertThat(raw).doesNotContain("Exif").doesNotContain("GPS-SECRET");

        String etag = image.headers().firstValue("ETag").orElseThrow();
        assertThat(getBytes(url, viewer.access(), etag).statusCode()).isEqualTo(304);
        assertThat(getBytes(url, null, null).statusCode()).isEqualTo(401);

        // Others see it through search and lookup.
        assertThat(JsonPath.<List<String>>read(search(viewer, owner.username()).body(), "$[*].avatarUrl")).containsExactly(url);
        assertThat(JsonPath.<String>read(Http.send(Http.bearer(Http.get(port, "/v1/accounts/lookup?q=" + owner.accountNumber()),
                viewer.access())).body(), "$.avatarUrl")).isEqualTo(url);

        HttpResponse<String> removed = Http.send(Http.bearer(Http.get(port, "/v1/me/avatar").DELETE(), owner.access()));
        assertThat(removed.statusCode()).isEqualTo(204);
        assertThat(JsonPath.<String>read(me(owner).body(), "$.avatarUrl")).isNull();
        assertThat(getBytes(url, viewer.access(), null).statusCode()).isEqualTo(404);
    }

    @Test
    void aTransparentPngBecomesAWhiteBackedJpeg() throws Exception {
        Account owner = newAccount();
        BufferedImage png = new BufferedImage(300, 300, BufferedImage.TYPE_INT_ARGB);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(png, "png", bytes);

        HttpResponse<String> set = putAvatar(owner, Base64.getEncoder().encodeToString(bytes.toByteArray()));

        assertThat(set.statusCode()).as(set.body()).isEqualTo(200);
        BufferedImage stored = ImageIO.read(new ByteArrayInputStream(getBytes(JsonPath.read(set.body(), "$.avatarUrl"),
                owner.access(), null).body()));
        assertThat(new Color(stored.getRGB(128, 128)).getRed()).isGreaterThan(240);
    }

    @Test
    void badAvatarsAreRefusedWithoutBeingDecoded() throws Exception {
        Account owner = newAccount();
        for (String bad : List.of(Base64.getEncoder().encodeToString("not an image at all".getBytes(StandardCharsets.UTF_8)),
                "%%%not-base64%%%",
                Base64.getEncoder().encodeToString(pngHeader(20_000, 20_000)),
                Base64.getEncoder().encodeToString(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0, 1, 2}))) {
            assertProblem(putAvatar(owner, bad), 400, "AVATAR_INVALID");
        }
        byte[] tooLarge = new byte[1_048_577];
        tooLarge[0] = (byte) 0xFF;
        tooLarge[1] = (byte) 0xD8;
        tooLarge[2] = (byte) 0xFF;
        assertProblem(putAvatar(owner, Base64.getEncoder().encodeToString(tooLarge)), 400, "AVATAR_INVALID");
        assertThat(jdbc.queryForObject("select count(*) from user_avatar where user_id = ?::uuid", Integer.class, owner.id()))
                .isZero();
    }

    // ---- rule 6 (AC-5) / EC-8 / EC-9 ----

    @Test
    void changingThePasswordEndsEveryOtherSessionAndReturnsANewOne() {
        Account owner = newAccount();
        String otherPhone = owner.refresh();

        HttpResponse<String> changed = changePassword(owner, PASSWORD, "matkhauMoi2025");

        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
        String newRefresh = JsonPath.read(changed.body(), "$.refreshToken");
        assertThat(newRefresh).isNotEqualTo(otherPhone);
        // EC-9: the other phone's refresh token is dead; this phone's new one works.
        assertThat(Http.send(Http.postJson(port, "/v1/auth/refresh", AuthFlowIT.refresh(otherPhone))).statusCode()).isEqualTo(401);
        assertThat(Http.send(Http.postJson(port, "/v1/auth/refresh", AuthFlowIT.refresh(newRefresh))).statusCode()).isEqualTo(200);
        assertProblem(Http.send(Http.postJson(port, "/v1/auth/login", AuthFlowIT.login(owner.email(), PASSWORD))),
                401, "INVALID_CREDENTIALS");
        assertThat(Http.send(Http.postJson(port, "/v1/auth/login", AuthFlowIT.login(owner.email(), "matkhauMoi2025")))
                .statusCode()).isEqualTo(200);
    }

    @Test
    void aWrongCurrentPasswordAWeakOrSameNewOneAndGoogleOnlyAccountsAreRefused() {
        Account owner = newAccount();
        assertProblem(changePassword(owner, "saimatkhau1", "matkhauMoi2025"), 400, "CURRENT_PASSWORD_INVALID");
        assertProblem(changePassword(owner, PASSWORD, PASSWORD), 400, "PASSWORD_UNCHANGED");
        assertProblem(changePassword(owner, PASSWORD, "short"), 400, "VALIDATION_FAILED");

        UserEntity google = users.save(UserEntity.withGoogle(AuthFlowIT.newEmail(), "sub-" + AuthFlowIT.newUsername(),
                AuthFlowIT.newAccountNumber(), 0, Instant.now()));
        String googleAccess = jwt.issue(google.getId(), Role.USER).value();
        assertProblem(Http.send(Http.authedPostJson(port, googleAccess, "/v1/me/password",
                "{\"currentPassword\":\"x\",\"newPassword\":\"matkhauMoi2025\"}")), 409, "PASSWORD_NOT_SET");
    }

    @Test
    void guessingTheCurrentPasswordIsLimited() {
        Account owner = newAccount();
        for (int i = 0; i < 5; i++) {
            assertProblem(changePassword(owner, "saimatkhau" + i, "matkhauMoi2025"), 400, "CURRENT_PASSWORD_INVALID");
        }
        assertProblem(changePassword(owner, PASSWORD, "matkhauMoi2025"), 429, "RATE_LIMITED");
    }

    // ---- rule 8 (AC-6) / EC-10 ----

    @Test
    void deletingAnAccountRemovesItsDataRetiresItsNumberAndHoldsItsName() {
        Account doomed = newAccount();
        Account friend = newAccount();
        assertThat(Http.send(Http.authedPostJson(port, friend.access(), "/v1/payees",
                "{\"recipient\":\"" + doomed.accountNumber() + "\"}")).statusCode()).isEqualTo(201);
        assertThat(Http.send(Http.authedPostJson(port, doomed.access(), "/v1/payees",
                "{\"recipient\":\"" + friend.accountNumber() + "\"}")).statusCode()).isEqualTo(201);

        // EC-10: a wrong password deletes nothing.
        assertProblem(delete(doomed, "{\"password\":\"saimatkhau1\"}"), 400, "DELETION_CONFIRMATION_INVALID");
        assertThat(users.findById(java.util.UUID.fromString(doomed.id()))).isPresent();

        assertThat(delete(doomed, "{\"password\":\"" + PASSWORD + "\"}").statusCode()).isEqualTo(204);

        assertThat(users.findById(java.util.UUID.fromString(doomed.id()))).isEmpty();
        assertProblem(Http.send(Http.postJson(port, "/v1/auth/login", AuthFlowIT.login(doomed.email(), PASSWORD))),
                401, "INVALID_CREDENTIALS");
        assertThat(Http.send(Http.postJson(port, "/v1/auth/refresh", AuthFlowIT.refresh(doomed.refresh()))).statusCode())
                .isEqualTo(401);
        assertProblem(me(doomed), 401, "UNAUTHORIZED");
        assertProblem(search(doomed, "ab"), 401, "UNAUTHORIZED");
        assertThat(JsonPath.<List<Object>>read(search(friend, doomed.username()).body(), "$")).isEmpty();
        assertProblem(Http.send(Http.bearer(Http.get(port, "/v1/accounts/lookup?q=" + doomed.accountNumber()), friend.access())),
                404, "ACCOUNT_NOT_FOUND");
        assertThat(JsonPath.<List<String>>read(Http.send(Http.bearer(Http.get(port, "/v1/payees"), friend.access())).body(),
                "$[*].accountNumber")).doesNotContain(doomed.accountNumber());
        assertThat(jdbc.queryForObject("select count(*) from payee where owner_id = ?::uuid or recipient_id = ?::uuid",
                Integer.class, doomed.id(), doomed.id())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from refresh_token where user_id = ?::uuid", Integer.class, doomed.id()))
                .isZero();

        assertThat(jdbc.queryForObject("select count(*) from retired_account_number where account_number = ?", Integer.class,
                doomed.accountNumber())).isOne();
        assertAvailability(doomed.username(), false, "TAKEN");
        assertProblem(register(AuthFlowIT.newEmail(), doomed.username()), 409, "USERNAME_TAKEN");
        // The email is free again: the same person may sign up anew (a new number).
        HttpResponse<String> again = register(doomed.email(), AuthFlowIT.newUsername());
        assertThat(again.statusCode()).isEqualTo(201);
        assertThat(JsonPath.<String>read(again.body(), "$.user.accountNumber")).isNotEqualTo(doomed.accountNumber());
    }

    @Test
    void aGoogleOnlyAccountConfirmsDeletionByTypingItsUsername() {
        UserEntity google = users.save(UserEntity.withGoogle(AuthFlowIT.newEmail(), "sub-" + AuthFlowIT.newUsername(),
                AuthFlowIT.newAccountNumber(), 0, Instant.now()));
        String access = jwt.issue(google.getId(), Role.USER).value();
        String username = AuthFlowIT.newUsername();
        Http.send(Http.bearer(Http.postJson(port, "/v1/me/username", "{\"username\":\"" + username + "\"}")
                .PUT(HttpRequest.BodyPublishers.ofString("{\"username\":\"" + username + "\"}")), access));

        assertProblem(Http.send(Http.authedPostJson(port, access, "/v1/me/deletion", "{\"confirmation\":\"someone\"}")),
                400, "DELETION_CONFIRMATION_INVALID");
        assertProblem(Http.send(Http.authedPostJson(port, access, "/v1/me/deletion", "{}")),
                400, "DELETION_CONFIRMATION_INVALID");
        assertThat(Http.send(Http.authedPostJson(port, access, "/v1/me/deletion",
                "{\"confirmation\":\" @" + username.toUpperCase(java.util.Locale.ROOT) + " \"}")).statusCode()).isEqualTo(204);
        assertThat(users.findById(google.getId())).isEmpty();
    }

    // ---- helpers ----

    private Account newAccount() {
        return newAccount(AuthFlowIT.newUsername());
    }

    private Account newAccount(String username) {
        String email = AuthFlowIT.newEmail();
        HttpResponse<String> response = register(email, username);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return new Account(JsonPath.read(response.body(), "$.user.id"), JsonPath.read(response.body(), "$.accessToken"),
                JsonPath.read(response.body(), "$.refreshToken"), username,
                JsonPath.read(response.body(), "$.user.accountNumber"), email);
    }

    private HttpResponse<String> register(String email, String username) {
        return Http.send(Http.postJson(port, "/v1/auth/register", "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                + "\",\"username\":\"" + username + "\"}"));
    }

    private void assertAvailability(String username, boolean available, String reason) {
        HttpResponse<String> response = Http.send(Http.get(port, "/v1/auth/username-available?username=" + encode(username)));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(JsonPath.<Boolean>read(response.body(), "$.available")).as(username).isEqualTo(available);
        assertThat(JsonPath.<String>read(response.body(), "$.reason")).as(username).isEqualTo(reason);
    }

    private HttpResponse<String> setUsername(Account account, String username) {
        String json = "{\"username\":\"" + username + "\"}";
        return Http.send(Http.bearer(Http.postJson(port, "/v1/me/username", json).PUT(HttpRequest.BodyPublishers.ofString(json)),
                account.access()));
    }

    private HttpResponse<String> search(Account caller, String q) {
        return Http.send(Http.bearer(Http.get(port, "/v1/accounts/search?q=" + encode(q)), caller.access()));
    }

    private HttpResponse<String> me(Account account) {
        return Http.send(Http.bearer(Http.get(port, "/v1/me"), account.access()));
    }

    private HttpResponse<String> putAvatar(Account account, String base64) {
        String json = "{\"imageBase64\":\"" + base64 + "\"}";
        return Http.send(Http.bearer(Http.postJson(port, "/v1/me/avatar", json).PUT(HttpRequest.BodyPublishers.ofString(json)),
                account.access()));
    }

    private HttpResponse<String> changePassword(Account account, String current, String next) {
        return Http.send(Http.authedPostJson(port, account.access(), "/v1/me/password",
                "{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + next + "\"}"));
    }

    private HttpResponse<String> delete(Account account, String json) {
        return Http.send(Http.authedPostJson(port, account.access(), "/v1/me/deletion", json));
    }

    private HttpResponse<byte[]> getBytes(String path, String access, String ifNoneMatch) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET();
        if (access != null) {
            request.header("Authorization", "Bearer " + access);
        }
        if (ifNoneMatch != null) {
            request.header("If-None-Match", ifNoneMatch);
        }
        return BINARY.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    /** A real JPEG with an APP1 "Exif" segment carrying a fake GPS marker right after SOI. */
    private static byte[] jpegWithExif(int width, int height) throws IOException {
        BufferedImage picture = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = picture.createGraphics();
        g.setColor(new Color(31, 94, 255));
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        ImageIO.write(picture, "jpg", plain);
        byte[] jpeg = plain.toByteArray();
        byte[] payload = "Exif\0\0GPS-SECRET 10.7769N 106.7009E".getBytes(StandardCharsets.ISO_8859_1);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2); // SOI
        out.write(0xFF);
        out.write(0xE1);
        out.write((payload.length + 2) >> 8);
        out.write((payload.length + 2) & 0xFF);
        out.write(payload);
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    /** Only a PNG signature and an IHDR claiming {@code width} x {@code height}: decoding it would need gigabytes. */
    private static byte[] pngHeader(int width, int height) {
        ByteBuffer ihdr = ByteBuffer.allocate(17);
        ihdr.put("IHDR".getBytes(StandardCharsets.US_ASCII)).putInt(width).putInt(height)
                .put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
        CRC32 crc = new CRC32();
        crc.update(ihdr.array());
        ByteBuffer png = ByteBuffer.allocate(8 + 4 + 17 + 4);
        png.put(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'}).putInt(13).put(ihdr.array())
                .putInt((int) crc.getValue());
        return png.array();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
