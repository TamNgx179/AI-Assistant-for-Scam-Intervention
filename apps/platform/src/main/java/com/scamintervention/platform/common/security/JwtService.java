package com.scamintervention.platform.common.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.nimbusds.jose.proc.SecurityContext;
import com.scamintervention.platform.config.AppProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

/**
 * Issues and verifies HS256 access tokens. Verification (signature, algorithm pinned to HS256,
 * exp/nbf with the default 60 s skew, issuer, a known role, a UUID subject) is Spring Security's
 * NimbusJwtDecoder; this class only adds the claims to check.
 */
@Component
public class JwtService {

    public static final String ISSUER = "scam-intervention-platform";
    public static final String ROLE_CLAIM = "role";

    private static final Set<String> ROLES = Set.of(Role.USER.name(), Role.REVIEWER.name(), Role.ADMIN.name());

    private final JwtEncoder encoder;
    private final NimbusJwtDecoder decoder;
    private final Duration accessTokenTtl;
    private final Clock clock;

    @Autowired
    public JwtService(AppProperties properties) {
        this(properties.auth().jwtSecret(), properties.auth().accessTokenTtl(), Clock.systemUTC());
    }

    JwtService(String base64Secret, Duration accessTokenTtl, Clock clock) {
        SecretKey key = new SecretKeySpec(Base64.getDecoder().decode(base64Secret.trim()), "HmacSHA256");
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<SecurityContext>(key));
        this.decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        this.decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(ISSUER),
                new JwtClaimValidator<String>(ROLE_CLAIM, role -> role != null && ROLES.contains(role)),
                new JwtClaimValidator<String>("sub", JwtService::isUuid)));
        this.accessTokenTtl = accessTokenTtl;
        this.clock = clock;
    }

    /** A signed access token for {@code userId} with its role, valid for the configured TTL. */
    public IssuedAccessToken issue(UUID userId, Role role) {
        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(userId.toString())
                .issuedAt(now)
                .expiresAt(now.plus(accessTokenTtl))
                .id(UUID.randomUUID().toString())
                .claim(ROLE_CLAIM, role.name())
                .build();
        String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
        return new IssuedAccessToken(token, accessTokenTtl.toSeconds());
    }

    public JwtDecoder decoder() {
        return decoder;
    }

    private static boolean isUuid(String value) {
        try {
            return value != null && UUID.fromString(value).toString().equals(value);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public record IssuedAccessToken(String value, long expiresInSeconds) {
    }
}
