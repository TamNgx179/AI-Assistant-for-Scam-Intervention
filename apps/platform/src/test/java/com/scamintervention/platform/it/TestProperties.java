package com.scamintervention.platform.it;

/**
 * application.yml has no default for passwords, so tests must supply them. The values are
 * never used for a connection: {@code @ServiceConnection} provides the containers' own.
 */
public final class TestProperties {

    static final String POSTGRES_PASSWORD = "POSTGRES_PASSWORD=unused-service-connection";
    static final String REDIS_PASSWORD = "REDIS_PASSWORD=unused-service-connection";
    static final String RABBITMQ_PASSWORD = "RABBITMQ_PASSWORD=unused-service-connection";
    /** Test-only HS256 key (48 bytes, base64). Never used outside tests. */
    static final String JWT_SECRET_VALUE = "dGVzdC1vbmx5LWp3dC1zZWNyZXQtZm9yLWludGVncmF0aW9uLXRlc3RzLTQ4Ynl0ZXMh";
    static final String JWT_SECRET = "JWT_SECRET=" + JWT_SECRET_VALUE;
    static final String REVIEWER_PHONE_VALUE = "0987000111";
    static final String REVIEWER_PASSWORD_VALUE = "reviewer-pass-1";
    static final String REVIEWER_PHONE = "REVIEWER_PHONE=" + REVIEWER_PHONE_VALUE;
    static final String REVIEWER_PASSWORD = "REVIEWER_PASSWORD=" + REVIEWER_PASSWORD_VALUE;
    /** Every api IT shares 127.0.0.1; limits are tested in AuthLimitsIT with their own values. */
    static final String RELAXED_REGISTER = "app.auth.rate-limit.register-per-ip=100000";
    static final String RELAXED_LOGIN_IP = "app.auth.rate-limit.login-per-ip=100000";
    static final String RELAXED_LOGIN_PHONE = "app.auth.rate-limit.login-per-phone=100000";
    static final String RELAXED_REFRESH = "app.auth.rate-limit.refresh-per-user=100000";

    /** Random management port, so a locally running api on 8081 cannot clash. */
    static final String RANDOM_MANAGEMENT_PORT = "management.server.port=0";

    private TestProperties() {
    }
}
