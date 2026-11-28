package com.scamintervention.platform.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

import javax.crypto.spec.SecretKeySpec;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.nimbusds.jose.proc.SecurityContext;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/** EC-8 at unit level: what the verifier accepts and every way it must refuse. */
class JwtServiceTest {

    private static final String SECRET = Base64.getEncoder().encodeToString("k".repeat(48).getBytes(StandardCharsets.UTF_8));
    private static final String OTHER_SECRET = Base64.getEncoder().encodeToString("z".repeat(48).getBytes(StandardCharsets.UTF_8));

    private final JwtService service = new JwtService(SECRET, Duration.ofMinutes(15), Clock.systemUTC());

    @Test
    void issuedTokenCarriesSubjectRoleIssuerAndFifteenMinuteExpiry() {
        UUID user = UUID.randomUUID();
        JwtService.IssuedAccessToken issued = service.issue(user, Role.REVIEWER);

        Jwt jwt = service.decoder().decode(issued.value());

        assertThat(issued.expiresInSeconds()).isEqualTo(900);
        assertThat(jwt.getSubject()).isEqualTo(user.toString());
        assertThat(jwt.getClaimAsString("role")).isEqualTo("REVIEWER");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo(JwtService.ISSUER);
        assertThat(jwt.getId()).isNotBlank();
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(15));
        assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() {
        String forged = new JwtService(OTHER_SECRET, Duration.ofMinutes(15), Clock.systemUTC())
                .issue(UUID.randomUUID(), Role.REVIEWER).value();

        assertThatThrownBy(() -> service.decoder().decode(forged)).isInstanceOf(JwtException.class);
    }

    @Test
    void unsignedAlgNoneTokenIsRejected() {
        String header = b64("{\"alg\":\"none\",\"typ\":\"JWT\"}");
        String payload = b64("{\"iss\":\"" + JwtService.ISSUER + "\",\"sub\":\"" + UUID.randomUUID()
                + "\",\"role\":\"REVIEWER\",\"exp\":" + (Instant.now().getEpochSecond() + 600) + "}");

        assertThatThrownBy(() -> service.decoder().decode(header + "." + payload + ".")).isInstanceOf(JwtException.class);
    }

    @Test
    void expiredTokenIsRejected() {
        Clock twoHoursAgo = Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC);
        String expired = new JwtService(SECRET, Duration.ofMinutes(15), twoHoursAgo).issue(UUID.randomUUID(), Role.USER).value();

        assertThatThrownBy(() -> service.decoder().decode(expired)).isInstanceOf(JwtException.class);
    }

    @Test
    void validSignatureButWrongIssuerRoleOrSubjectIsRejected() {
        assertThatThrownBy(() -> service.decoder().decode(sign("someone-else", UUID.randomUUID().toString(), "USER")))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> service.decoder().decode(sign(JwtService.ISSUER, UUID.randomUUID().toString(), "SUPERUSER")))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> service.decoder().decode(sign(JwtService.ISSUER, "not-a-uuid", "USER")))
                .isInstanceOf(JwtException.class);
        assertThat(service.decoder().decode(sign(JwtService.ISSUER, UUID.randomUUID().toString(), "USER"))).isNotNull();
    }

    /** A correctly signed token with arbitrary claims, to test the claim validators alone. */
    private static String sign(String issuer, String subject, String role) {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<SecurityContext>(
                new SecretKeySpec(Base64.getDecoder().decode(SECRET), "HmacSHA256")));
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(issuer).subject(subject).issuedAt(now)
                .expiresAt(now.plusSeconds(600)).claim("role", role).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    private static String b64(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
}
