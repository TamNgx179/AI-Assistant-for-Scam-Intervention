package com.scamintervention.platform.it;

/**
 * application.yml has no default for passwords, so tests must supply them. The values are
 * never used for a connection: {@code @ServiceConnection} provides the containers' own.
 */
final class TestProperties {

    static final String POSTGRES_PASSWORD = "POSTGRES_PASSWORD=unused-service-connection";
    static final String REDIS_PASSWORD = "REDIS_PASSWORD=unused-service-connection";
    static final String RABBITMQ_PASSWORD = "RABBITMQ_PASSWORD=unused-service-connection";
    /** Random management port, so a locally running api on 8081 cannot clash. */
    static final String RANDOM_MANAGEMENT_PORT = "management.server.port=0";

    private TestProperties() {
    }
}
