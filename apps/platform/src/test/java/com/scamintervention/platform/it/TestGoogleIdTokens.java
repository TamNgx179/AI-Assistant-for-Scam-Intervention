package com.scamintervention.platform.it;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;

/**
 * A stand-in for Google's key endpoint: an in-process JWKS server with a test RSA key, and a
 * signer for ID tokens with Google's claim shape. Google itself is an external boundary the tests
 * do not own; everything on our side (decoder, validators, nonce, linking) runs for real.
 */
final class TestGoogleIdTokens {

    private static final RSAKey KEY = generate("test-google-key");
    /** Same shape, never published in the JWKS: a token signed with it must be refused. */
    private static final RSAKey FOREIGN_KEY = generate("test-google-key");
    private static volatile HttpServer server;

    private TestGoogleIdTokens() {
    }

    static synchronized String jwkSetUri() {
        if (server == null) {
            try {
                HttpServer started = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                byte[] body = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
                started.createContext("/oauth2/v3/certs", exchange -> {
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(body);
                    }
                });
                started.start();
                server = started;
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/oauth2/v3/certs";
    }

    /** A valid token for the test Web client, issued now, with the given identity and nonce. */
    static String valid(String sub, String email, String name, String nonce) {
        return sign(KEY, claims -> {
            claims.subject(sub).claim("email", email).claim("name", name).claim("nonce", nonce);
        });
    }

    /** A valid token, then {@code change} applied to its claims (to break exactly one rule). */
    static String with(String sub, String email, String nonce, Consumer<JWTClaimsSet.Builder> change) {
        return sign(KEY, claims -> {
            claims.subject(sub).claim("email", email).claim("nonce", nonce);
            change.accept(claims);
        });
    }

    static String signedWithAnUnpublishedKey(String sub, String email, String nonce) {
        return sign(FOREIGN_KEY, claims -> claims.subject(sub).claim("email", email).claim("nonce", nonce));
    }

    private static String sign(RSAKey key, Consumer<JWTClaimsSet.Builder> customise) {
        Instant now = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer("https://accounts.google.com")
                .audience(List.of(TestProperties.GOOGLE_WEB_CLIENT_ID_VALUE))
                .claim("azp", TestProperties.GOOGLE_ANDROID_CLIENT_ID_VALUE)
                .claim("email_verified", true)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(3600)));
        customise.accept(claims);
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims.build());
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static RSAKey generate(String keyId) {
        try {
            return new RSAKeyGenerator(2048).keyID(keyId).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
