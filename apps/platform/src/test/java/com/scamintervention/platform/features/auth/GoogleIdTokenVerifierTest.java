package com.scamintervention.platform.features.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidationException;

/** P23c: a refused Google token names the failed claims, and only their names. */
class GoogleIdTokenVerifierTest {

    static final String WEB = "web.apps.googleusercontent.com";
    static final String ANDROID = "android.apps.googleusercontent.com";
    static final String EMAIL = "someone@example.com";
    static final String TOKEN = "eyJhbGciOiJSUzI1NiJ9.secret-payload.signature";

    final OAuth2TokenValidator<Jwt> validator = GoogleIdTokenVerifier.validator(WEB, Set.of(WEB, ANDROID));

    private static Jwt.Builder token() {
        Instant now = Instant.now();
        return Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .issuer("https://accounts.google.com")
                .audience(List.of(WEB))
                .claim("azp", ANDROID)
                .claim("email", EMAIL)
                .claim("email_verified", true)
                .subject("1234567890")
                .issuedAt(now.minusSeconds(10))
                .expiresAt(now.plusSeconds(3600));
    }

    private List<String> rejected(Jwt jwt) {
        OAuth2TokenValidatorResult result = validator.validate(jwt);
        if (!result.hasErrors()) {
            return List.of();
        }
        return GoogleIdTokenVerifier.rejectedClaims(new JwtValidationException("refused", result.getErrors()));
    }

    @Test
    void aValidTokenHasNoRejectedClaim() {
        assertThat(rejected(token().build())).isEmpty();
    }

    @Test
    void anUnknownAndroidClientIsReportedAsAzp() {
        assertThat(rejected(token().claim("azp", "new-android.apps.googleusercontent.com").build())).containsExactly("azp");
    }

    @Test
    void eachClaimIsNamedOnItsOwn() {
        assertThat(rejected(token().audience(List.of("other.apps.googleusercontent.com")).build())).containsExactly("aud");
        assertThat(rejected(token().issuer("https://evil.example").build())).containsExactly("iss");
        assertThat(rejected(token().claim("email_verified", false).build())).containsExactly("email_verified");
    }

    @Test
    void anExpiredTokenIsReportedAsExpIat() {
        Instant past = Instant.now().minusSeconds(7200);
        assertThat(rejected(token().issuedAt(past).expiresAt(past.plusSeconds(60)).build())).containsExactly("exp/iat");
    }

    @Test
    void severalBadClaimsAreAllNamedInCheckOrder() {
        Jwt jwt = token().audience(List.of("other")).claim("azp", "other").claim("email_verified", "false").build();
        assertThat(rejected(jwt)).containsExactly("aud", "azp", "email_verified");
    }

    @Test
    void theReportNeverCarriesTheTokenOrAClaimValue() {
        Jwt jwt = token().audience(List.of("other")).claim("azp", "leaky-client-id").build();
        String report = rejected(jwt).toString();
        assertThat(report).doesNotContain(TOKEN, EMAIL, "leaky-client-id", "other", "secret-payload");
    }

    @Test
    void aBrokenSignatureOrFormatHasNoClaimNames() {
        assertThat(GoogleIdTokenVerifier.rejectedClaims(new BadJwtException("bad signature"))).isEmpty();
    }
}
