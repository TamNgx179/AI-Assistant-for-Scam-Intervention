package com.scamintervention.platform.features.auth;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.scamintervention.platform.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

/**
 * Checks a Google ID token with Google's public keys only (no client secret): RS256 signature from
 * the JWKS, issuer, audience = our Web client id, {@code azp} among our client ids, expiry with 60 s
 * skew, and a verified email. Deliberately not a {@code JwtDecoder} bean, so it can never be
 * mistaken for the decoder of our own access tokens.
 */
@Component
@Profile("api")
class GoogleIdTokenVerifier {

    private static final Logger log = LoggerFactory.getLogger(GoogleIdTokenVerifier.class);
    static final Set<String> ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");

    private final NimbusJwtDecoder decoder;

    GoogleIdTokenVerifier(AppProperties properties) {
        AppProperties.Google google = properties.auth().google();
        SimpleClientHttpRequestFactory http = new SimpleClientHttpRequestFactory();
        http.setConnectTimeout(Duration.ofSeconds(3));
        http.setReadTimeout(Duration.ofSeconds(5));
        this.decoder = NimbusJwtDecoder.withJwkSetUri(google.jwkSetUri())
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .restOperations(new RestTemplate(http))
                .build();
        Set<String> azp = new HashSet<>();
        azp.add(google.webClientId());
        if (google.allowedClientIds() != null) {
            google.allowedClientIds().stream().map(String::strip).filter(id -> !id.isEmpty()).forEach(azp::add);
        }
        decoder.setJwtValidator(validator(google.webClientId(), Set.copyOf(azp)));
    }

    /** The verified identity carried by a Google ID token. */
    record GoogleIdentity(String subject, String email, String name, String nonce) {
        @Override
        public String toString() {
            return "GoogleIdentity[subject=***]";
        }
    }

    /** The identity, or empty when the token is not a valid Google ID token for this app. */
    Optional<GoogleIdentity> verify(String idToken) {
        Jwt jwt;
        try {
            jwt = decoder.decode(idToken);
        } catch (JwtException e) {
            // Names of the failed claims only (never the token or a claim value), so a refused
            // sign-in can be diagnosed from the log: e.g. claims=[azp] for an unknown Android client.
            log.info("google_token_rejected ({}) claims={}", e.getClass().getSimpleName(), rejectedClaims(e));
            return Optional.empty();
        }
        Optional<String> email = EmailAddresses.normalize(jwt.getClaimAsString("email"));
        String subject = jwt.getSubject();
        if (email.isEmpty() || subject == null || subject.isBlank() || subject.length() > 255) {
            log.info("google_token_rejected (missing sub or email)");
            return Optional.empty();
        }
        return Optional.of(new GoogleIdentity(subject, email.get(), jwt.getClaimAsString("name"), jwt.getClaimAsString("nonce")));
    }

    /**
     * The claims a validator refused, in check order: our own claim checks by name, the timestamp
     * validator as "exp/iat". Empty for failures that are not claim checks (signature, format).
     */
    static List<String> rejectedClaims(JwtException e) {
        if (!(e instanceof JwtValidationException validation)) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (OAuth2Error error : validation.getErrors()) {
            String description = error.getDescription() == null ? "" : error.getDescription();
            String claim = description.startsWith(CLAIM_PREFIX) ? description.substring(CLAIM_PREFIX.length()) : "exp/iat";
            if (!names.contains(claim)) {
                names.add(claim);
            }
        }
        return List.copyOf(names);
    }

    static OAuth2TokenValidator<Jwt> validator(String audience, Set<String> authorisedParties) {
        OAuth2TokenValidator<Jwt> claims = jwt -> {
            List<OAuth2Error> errors = new ArrayList<>();
            String issuer = jwt.getClaimAsString("iss");
            if (issuer == null || !ISSUERS.contains(issuer)) {
                errors.add(error("iss"));
            }
            List<String> aud = jwt.getAudience();
            if (aud == null || !aud.contains(audience)) {
                errors.add(error("aud"));
            }
            String azp = jwt.getClaimAsString("azp");
            if (azp != null && !authorisedParties.contains(azp)) {
                errors.add(error("azp"));
            }
            if (!Boolean.TRUE.equals(emailVerified(jwt.getClaims().get("email_verified")))) {
                errors.add(error("email_verified"));
            }
            if (jwt.getExpiresAt() == null || jwt.getIssuedAt() == null) {
                errors.add(error("exp/iat"));
            }
            return errors.isEmpty() ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(errors);
        };
        return new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(Duration.ofSeconds(60)), claims);
    }

    /** Google sends a boolean; some libraries historically sent the string "true". */
    private static final String CLAIM_PREFIX = "Invalid Google ID token claim: ";

    private static Boolean emailVerified(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        return value instanceof String s ? Boolean.valueOf(s) : Boolean.FALSE;
    }

    private static OAuth2Error error(String claim) {
        return new OAuth2Error("invalid_token", CLAIM_PREFIX + claim, null);
    }
}
