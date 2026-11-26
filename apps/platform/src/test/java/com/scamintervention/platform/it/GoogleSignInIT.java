package com.scamintervention.platform.it;

import static com.scamintervention.platform.it.AuthFlowIT.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;
import com.scamintervention.platform.features.featureflag.Feature;
import com.scamintervention.platform.features.featureflag.FeatureFlags;
import com.scamintervention.platform.features.featureflag.FeatureFlagsTestAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * P4c Google sign-in over real HTTP: nonce challenge, ID token checks (signature from the JWKS,
 * iss, aud, azp, exp, email_verified), account creation and linking, including taking an
 * unverified account back from whoever registered someone else's email.
 */
@ApiIntegrationTest
class GoogleSignInIT {

    private static final String PASSWORD = "matkhau2024";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    FeatureFlags flags;

    @AfterEach
    void switchEverythingBackOn() {
        FeatureFlagsTestAccess.enableAll(jdbc, flags);
    }

    @DynamicPropertySource
    static void googleKeys(DynamicPropertyRegistry registry) {
        registry.add("app.auth.google.jwk-set-uri", TestGoogleIdTokens::jwkSetUri);
    }

    // ---- AC-4 ----

    @Test
    void firstSignInCreatesTheAccountAndTheNextOneSignsIntoIt() {
        String email = AuthFlowIT.newEmail();
        String sub = newSub();

        HttpResponse<String> first = signIn(sub, email.toUpperCase(java.util.Locale.ROOT), "Trần Thị B");

        assertThat(first.statusCode()).as(first.body()).isEqualTo(201);
        String userId = JsonPath.read(first.body(), "$.user.id");
        assertThat(JsonPath.<String>read(first.body(), "$.user.email")).isEqualTo(email);
        assertThat(first.body()).doesNotContain("displayName").doesNotContain("Trần Thị B");
        assertThat(JsonPath.<Boolean>read(first.body(), "$.user.emailVerified")).isTrue();
        assertThat(JsonPath.<String>read(first.body(), "$.user.role")).isEqualTo("USER");
        assertThat(jdbc.queryForObject("select password_hash from app_user where email = ?", String.class, email)).isNull();
        assertThat(jdbc.queryForObject("select balance_minor from app_user where email = ?", Long.class, email)).isEqualTo(50_000_000L);

        HttpResponse<String> second = signIn(sub, email, "Trần Thị B");

        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(second.body(), "$.user.id")).isEqualTo(userId);
        String access = JsonPath.read(second.body(), "$.accessToken");
        assertThat(Http.send(Http.bearer(Http.get(port, "/test-probe/me"), access)).body()).isEqualTo(userId + " USER");
    }

    @Test
    void theNonceIsOneTimeAndOnlyItsHashIsStored() {
        HttpResponse<String> start = start();
        assertThat(start.statusCode()).isEqualTo(200);
        String challengeId = JsonPath.read(start.body(), "$.challengeId");
        String nonce = JsonPath.read(start.body(), "$.nonce");
        assertThat(nonce).matches("[A-Za-z0-9_-]{43}");
        assertThat(Instant.parse(JsonPath.read(start.body(), "$.expiresAt")))
                .isBetween(Instant.now().plusSeconds(240), Instant.now().plusSeconds(310));
        assertThat(jdbc.queryForObject("select nonce_hash from oauth_challenge where id = ?::uuid", String.class, challengeId))
                .isEqualTo(AuthFlowIT.sha256(nonce));
    }

    @Test
    void aNewGoogleAccountStillHasToChooseAUsername() {
        String email = AuthFlowIT.newEmail();

        HttpResponse<String> response = signIn(newSub(), email, "  ");

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(JsonPath.<String>read(response.body(), "$.user.username")).isNull();
    }

    // ---- P10 rule 1 / AC-2 / EC-3 ----

    @Test
    void googleSignInOffRefusesBothCalls() {
        String challenge = JsonPath.read(start().body(), "$.challengeId");
        FeatureFlagsTestAccess.set(jdbc, flags, Feature.GOOGLE_SIGN_IN, false);

        HttpResponse<String> started = start();
        HttpResponse<String> completed = complete(challenge, TestGoogleIdTokens.valid(newSub(), AuthFlowIT.newEmail(), "A", "n"));

        assertProblem(started, 403, "FEATURE_DISABLED");
        assertThat(JsonPath.<String>read(started.body(), "$.feature")).isEqualTo("GOOGLE_SIGN_IN");
        assertProblem(completed, 403, "FEATURE_DISABLED");
    }

    @Test
    void registrationOffStillSignsExistingGoogleAccountsInButCreatesNoNewOne() {
        String existingEmail = AuthFlowIT.newEmail();
        String existingSub = newSub();
        assertThat(signIn(existingSub, existingEmail, "A").statusCode()).isEqualTo(201);
        FeatureFlagsTestAccess.set(jdbc, flags, Feature.REGISTRATION, false);
        String newEmail = AuthFlowIT.newEmail();

        HttpResponse<String> existing = signIn(existingSub, existingEmail, "A");
        HttpResponse<String> refused = signIn(newSub(), newEmail, "B");

        assertThat(existing.statusCode()).as(existing.body()).isEqualTo(200);
        assertProblem(refused, 403, "FEATURE_DISABLED");
        assertThat(JsonPath.<String>read(refused.body(), "$.feature")).isEqualTo("REGISTRATION");
        assertThat(jdbc.queryForObject("select count(*) from app_user where email = ?", Integer.class, newEmail)).isZero();
    }

    @Test
    void theIosClientIdIsAcceptedAsAuthorisedParty() {
        HttpResponse<String> start = start();
        String token = TestGoogleIdTokens.with(newSub(), AuthFlowIT.newEmail(), JsonPath.read(start.body(), "$.nonce"),
                claims -> claims.claim("azp", TestProperties.GOOGLE_IOS_CLIENT_ID_VALUE));

        assertThat(complete(JsonPath.read(start.body(), "$.challengeId"), token).statusCode()).isEqualTo(201);
    }

    // ---- EC-8 ----

    @Test
    void tokensBreakingAnyRuleAreRefusedAndCreateNothing() {
        List<Consumer<JWTClaimsSet.Builder>> broken = List.of(
                claims -> claims.audience("someone-else.apps.googleusercontent.com"),
                claims -> claims.issuer("https://evil.example.com"),
                claims -> claims.expirationTime(Date.from(Instant.now().minusSeconds(120))),
                claims -> claims.claim("email_verified", false),
                claims -> claims.claim("azp", "unknown-client.apps.googleusercontent.com"),
                claims -> claims.claim("email", "not-an-email"));
        for (Consumer<JWTClaimsSet.Builder> change : broken) {
            String email = AuthFlowIT.newEmail();
            HttpResponse<String> start = start();
            String token = TestGoogleIdTokens.with(newSub(), email, JsonPath.read(start.body(), "$.nonce"), change);

            assertProblem(complete(JsonPath.read(start.body(), "$.challengeId"), token), 401, "GOOGLE_TOKEN_INVALID");
            assertThat(jdbc.queryForObject("select count(*) from app_user where email = ?", Integer.class, email)).isZero();
        }
    }

    @Test
    void aTokenSignedWithAKeyGoogleDidNotPublishIsRefused() {
        HttpResponse<String> start = start();
        String token = TestGoogleIdTokens.signedWithAnUnpublishedKey(newSub(), AuthFlowIT.newEmail(),
                JsonPath.read(start.body(), "$.nonce"));

        assertProblem(complete(JsonPath.read(start.body(), "$.challengeId"), token), 401, "GOOGLE_TOKEN_INVALID");
        assertProblem(complete(JsonPath.read(start.body(), "$.challengeId"), "not.a.jwt"), 401, "GOOGLE_TOKEN_INVALID");
    }

    // ---- EC-9 ----

    @Test
    void aWrongMissingUsedOrExpiredChallengeIsRefused() {
        HttpResponse<String> start = start();
        String challengeId = JsonPath.read(start.body(), "$.challengeId");
        String nonce = JsonPath.read(start.body(), "$.nonce");
        String email = AuthFlowIT.newEmail();
        String sub = newSub();

        assertProblem(complete(challengeId, TestGoogleIdTokens.valid(sub, email, "A", "another-nonce")), 401, "GOOGLE_CHALLENGE_INVALID");
        assertProblem(complete(challengeId, TestGoogleIdTokens.with(sub, email, nonce, claims -> claims.claim("nonce", null))),
                401, "GOOGLE_CHALLENGE_INVALID");
        assertProblem(complete(UUID.randomUUID().toString(), TestGoogleIdTokens.valid(sub, email, "A", nonce)),
                401, "GOOGLE_CHALLENGE_INVALID");

        String token = TestGoogleIdTokens.valid(sub, email, "A", nonce);
        assertThat(complete(challengeId, token).statusCode()).isEqualTo(201);
        assertProblem(complete(challengeId, token), 401, "GOOGLE_CHALLENGE_INVALID");

        HttpResponse<String> late = start();
        jdbc.update("update oauth_challenge set expires_at = now() - interval '1 second' where id = ?::uuid",
                (String) JsonPath.read(late.body(), "$.challengeId"));
        assertProblem(complete(JsonPath.read(late.body(), "$.challengeId"),
                TestGoogleIdTokens.valid(sub, email, "A", JsonPath.read(late.body(), "$.nonce"))), 401, "GOOGLE_CHALLENGE_INVALID");
    }

    @Test
    void missingFieldsAreValidationErrors() {
        assertProblem(Http.send(Http.postJson(port, "/v1/auth/google", "{}")), 400, "VALIDATION_FAILED");
        assertProblem(Http.send(Http.postJson(port, "/v1/auth/google", "{\"challengeId\":\"nope\",\"idToken\":\"x\"}")),
                400, "MALFORMED_REQUEST");
    }

    // ---- EC-10 ----

    @Test
    void googleLinksToAVerifiedAccountWithTheSameEmailAndKeepsItsPassword() {
        String email = AuthFlowIT.newEmail();
        String userId = JsonPath.read(register(email).body(), "$.user.id");
        jdbc.update("update app_user set email_verified_at = now() where email = ?", email);

        HttpResponse<String> linked = signIn(newSub(), email, "A");

        assertThat(linked.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(linked.body(), "$.user.id")).isEqualTo(userId);
        assertThat(Http.send(Http.postJson(port, "/v1/auth/login", AuthFlowIT.login(email, PASSWORD))).statusCode()).isEqualTo(200);
    }

    // ---- EC-11 ----

    @Test
    void googleTakesBackAnUnverifiedAccountFromWhoeverSetItsPassword() {
        String email = AuthFlowIT.newEmail();
        HttpResponse<String> squatter = register(email);
        String userId = JsonPath.read(squatter.body(), "$.user.id");
        String squatterRefresh = JsonPath.read(squatter.body(), "$.refreshToken");

        HttpResponse<String> owner = signIn(newSub(), email, "Chủ thật");

        assertThat(owner.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(owner.body(), "$.user.id")).isEqualTo(userId);
        assertProblem(Http.send(Http.postJson(port, "/v1/auth/login", AuthFlowIT.login(email, PASSWORD))), 401, "INVALID_CREDENTIALS");
        assertProblem(Http.send(Http.postJson(port, "/v1/auth/refresh", AuthFlowIT.refresh(squatterRefresh))),
                401, "INVALID_REFRESH_TOKEN");
        assertThat(jdbc.queryForObject("select password_hash from app_user where id = ?::uuid", String.class, userId)).isNull();
    }

    // ---- P6 rule 5 / D-1 ----

    @Autowired
    org.springframework.amqp.rabbit.core.RabbitTemplate rabbit;

    @Test
    void linkingGoogleToAnExistingAccountPublishesTheSecurityNotice() {
        String email = AuthFlowIT.newEmail();
        String userId = JsonPath.read(register(email).body(), "$.user.id");
        jdbc.update("update app_user set email_verified_at = now() where email = ?", email);

        assertThat(signIn(newSub(), email, "A").statusCode()).isEqualTo(200);

        NotificationQueue.await(rabbit, userId, "SECURITY_GOOGLE_LINKED");
    }

    @Test
    void takingBackAnUnverifiedAccountForgetsTheDevicesOfWhoeverHeldIt() {
        String email = AuthFlowIT.newEmail();
        HttpResponse<String> squatter = register(email);
        String userId = JsonPath.read(squatter.body(), "$.user.id");
        String squatterAccess = JsonPath.read(squatter.body(), "$.accessToken");
        assertThat(Http.send(Http.authedPostJson(port, squatterAccess, "/v1/devices",
                "{\"token\":\"" + DeviceApiIT.newToken() + "\",\"platform\":\"ANDROID\"}")).statusCode()).isEqualTo(204);

        assertThat(signIn(newSub(), email, "Chủ thật").statusCode()).isEqualTo(200);

        assertThat(jdbc.queryForObject("select count(*) from device_token where user_id = ?::uuid", Integer.class, userId))
                .isZero();
        NotificationQueue.await(rabbit, userId, "SECURITY_GOOGLE_LINKED");
    }

    @Test
    void aNewGoogleAccountGetsNoLinkNotice() {
        String email = AuthFlowIT.newEmail();
        HttpResponse<String> created = signIn(newSub(), email, "A");
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(NotificationQueue.find(rabbit, JsonPath.read(created.body(), "$.user.id"), "SECURITY_GOOGLE_LINKED",
                java.time.Duration.ofSeconds(1))).isEmpty();
    }

    @Test
    void anEmailAlreadyLinkedToAnotherGoogleAccountIsAConflict() {
        String email = AuthFlowIT.newEmail();
        assertThat(signIn(newSub(), email, "A").statusCode()).isEqualTo(201);

        assertProblem(signIn(newSub(), email, "A"), 409, "GOOGLE_ACCOUNT_CONFLICT");
    }

    // ---- helpers ----

    private static String newSub() {
        return Long.toUnsignedString(UUID.randomUUID().getMostSignificantBits());
    }

    private HttpResponse<String> signIn(String sub, String email, String name) {
        HttpResponse<String> start = start();
        return complete(JsonPath.read(start.body(), "$.challengeId"),
                TestGoogleIdTokens.valid(sub, email, name, JsonPath.read(start.body(), "$.nonce")));
    }

    private HttpResponse<String> start() {
        return Http.send(Http.postJson(port, "/v1/auth/google/start", "{}"));
    }

    private HttpResponse<String> complete(String challengeId, String idToken) {
        return Http.send(Http.postJson(port, "/v1/auth/google",
                "{\"challengeId\":\"" + challengeId + "\",\"idToken\":\"" + idToken + "\"}"));
    }

    private HttpResponse<String> register(String email) {
        HttpResponse<String> response = Http.send(Http.postJson(port, "/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\",\"username\":\""
                        + AuthFlowIT.newUsername() + "\"}"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return response;
    }
}
