package com.scamintervention.platform.features.auth;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.featureflag.Feature;
import com.scamintervention.platform.features.featureflag.FeatureFlags;
import com.scamintervention.platform.features.auth.GoogleIdTokenVerifier.GoogleIdentity;
import com.scamintervention.platform.features.auth.dto.GoogleChallengeResponse;
import com.scamintervention.platform.features.auth.dto.TokenResponse;
import com.scamintervention.platform.features.auth.schema.OAuthChallengeEntity;
import com.scamintervention.platform.features.auth.schema.OAuthChallengeRepository;
import com.scamintervention.platform.features.auth.schema.UserEntity;
import com.scamintervention.platform.features.auth.schema.UserRepository;
import com.scamintervention.platform.features.notification.DeviceService;
import com.scamintervention.platform.features.notification.NotificationPublisher;
import com.scamintervention.platform.features.notification.NotificationType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Google sign-in in two calls: {@code start} hands out a one-time nonce, then the app sends the
 * Google ID token that carries it. The nonce stops a token captured elsewhere from being replayed.
 */
@Service
@Profile("api")
class GoogleSignInService {

    private static final Logger log = LoggerFactory.getLogger(GoogleSignInService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final GoogleIdTokenVerifier verifier;
    private final OAuthChallengeRepository challenges;
    private final UserRepository users;
    private final RefreshTokenService refreshTokens;
    private final AuthService auth;
    private final DeviceService devices;
    private final NotificationPublisher notifications;
    private final TransactionTemplate transaction;
    private final FeatureFlags features;
    private final AppProperties.Auth config;

    GoogleSignInService(GoogleIdTokenVerifier verifier, OAuthChallengeRepository challenges, UserRepository users,
            RefreshTokenService refreshTokens, AuthService auth, DeviceService devices, NotificationPublisher notifications,
            TransactionTemplate transaction, FeatureFlags features, AppProperties properties) {
        this.features = features;
        this.verifier = verifier;
        this.challenges = challenges;
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.auth = auth;
        this.devices = devices;
        this.notifications = notifications;
        this.transaction = transaction;
        this.config = properties.auth();
    }

    /** The result of a sign-in: {@code created} is true when a new account was made. */
    record SignIn(boolean created, TokenResponse tokens) {
    }

    GoogleChallengeResponse start(String clientIp) {
        features.require(Feature.GOOGLE_SIGN_IN);
        auth.limit("google-ip", clientIp, config.rateLimit().googlePerIp());
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = Instant.now();
        Instant expiresAt = now.plus(config.google().challengeTtl());
        OAuthChallengeEntity challenge = challenges.save(
                new OAuthChallengeEntity(RefreshTokenService.sha256(nonce), expiresAt, now));
        return new GoogleChallengeResponse(challenge.getId(), nonce, expiresAt);
    }

    SignIn signIn(UUID challengeId, String idToken, String clientIp) {
        features.require(Feature.GOOGLE_SIGN_IN);
        auth.limit("google-ip", clientIp, config.rateLimit().googlePerIp());
        GoogleIdentity identity = verifier.verify(idToken).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED,
                "GOOGLE_TOKEN_INVALID", "The Google sign-in could not be verified. Try again."));
        if (identity.nonce() == null || identity.nonce().isBlank()) {
            throw challengeInvalid();
        }
        String nonceHash = RefreshTokenService.sha256(identity.nonce());
        try {
            return link(challengeId, nonceHash, identity);
        } catch (DataIntegrityViolationException concurrentSignUp) {
            // Another request created or linked the same account first: the second pass finds it.
            return link(challengeId, nonceHash, identity);
        }
    }

    private SignIn link(UUID challengeId, String nonceHash, GoogleIdentity identity) {
        Optional<SignIn> result = transaction.execute(status -> {
            Instant now = Instant.now();
            if (challenges.consume(challengeId, nonceHash, now) == 0) {
                return Optional.<SignIn>empty();
            }
            Optional<UserEntity> bySub = users.findByGoogleSub(identity.subject());
            if (bySub.isPresent()) {
                return Optional.of(new SignIn(false, auth.issueTokens(bySub.get())));
            }
            Optional<UserEntity> byEmail = users.findByEmail(identity.email());
            if (byEmail.isPresent()) {
                UserEntity user = byEmail.get();
                if (user.getGoogleSub() != null) {
                    throw new ApiException(HttpStatus.CONFLICT, "GOOGLE_ACCOUNT_CONFLICT",
                            "This email is already linked to another Google account.");
                }
                if (user.linkGoogle(identity.subject(), now)) {
                    int revoked = refreshTokens.revokeAllForUser(user.getId(), "GOOGLE_TAKEOVER");
                    // Phones of whoever held the unverified account must not get the owner's notices.
                    int removedDevices = devices.removeAllForUser(user.getId());
                    log.warn("google_takeover user={} unverifiedPasswordRemoved=true sessionsRevoked={} devicesRemoved={}",
                            user.getId(), revoked, removedDevices);
                }
                users.saveAndFlush(user);
                notifications.publish(user.getId(), NotificationType.SECURITY_GOOGLE_LINKED);
                return Optional.of(new SignIn(false, auth.issueTokens(user)));
            }
            // No account yet: this is a sign-up. Thrown inside the transaction, so the challenge stays unused.
            features.require(Feature.REGISTRATION);
            UserEntity created = users.saveAndFlush(UserEntity.withGoogle(identity.email(), identity.subject(),
                    auth.newAccountNumber(), config.initialBalanceMinor(), now));
            return Optional.of(new SignIn(true, auth.issueTokens(created)));
        });
        return result.orElseThrow(GoogleSignInService::challengeInvalid);
    }

    private static ApiException challengeInvalid() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "GOOGLE_CHALLENGE_INVALID",
                "The sign-in request expired or was already used. Start again.");
    }
}
