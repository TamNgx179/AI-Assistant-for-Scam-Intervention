import com.google.protobuf.gradle.id

plugins {
    java
    id("org.springframework.boot") version "4.1.3"
    id("io.spring.dependency-management") version "1.1.7"
    id("com.google.protobuf") version "0.10.1"
}

group = "com.scamintervention"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

// Versions come from the Spring Boot BOM; only libraries it does not manage are pinned here.
val archunitVersion = "1.5.1"
val resilience4jVersion = "2.4.0"
// OAuth2 access tokens for FCM HTTP v1 from the service account (worker only). 1.58.0 is under two weeks old.
val googleAuthVersion = "1.57.0"

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-amqp")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-grpc-client")
    implementation("com.google.protobuf:protobuf-java")
    implementation("io.grpc:grpc-protobuf")
    implementation("io.grpc:grpc-stub")
    implementation("io.github.resilience4j:resilience4j-circuitbreaker:$resilience4jVersion")
    implementation("io.github.resilience4j:resilience4j-bulkhead:$resilience4jVersion")
    implementation("com.google.auth:google-auth-library-oauth2-http:$googleAuthVersion")
    // P15 uses the core executor directly, without Spring scheduling AOP integration.
    implementation("net.javacrumbs.shedlock:shedlock-core:6.10.0")
    implementation("net.javacrumbs.shedlock:shedlock-provider-jdbc-template:6.10.0")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-rabbitmq")
    testImplementation("com.tngtech.archunit:archunit-junit5:$archunitVersion")
    testImplementation("io.grpc:grpc-inprocess")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// The contract lives at the repo root (proto/ai/v1/risk.proto), shared with the Node stub.
sourceSets {
    main {
        proto {
            srcDir("../../proto")
        }
    }
}

// The Spring Boot Gradle plugin applies the "grpc" codegen plugin to every generateProto task when
// com.google.protobuf is present, but the protoc/protoc-gen-grpc-java versions it derives from the
// runtime classpath stay empty with io.spring.dependency-management. Declare the two executables with
// the Boot 4.1.3 BOM values (protobuf-java 4.36.2, grpc-java 1.84.1) so generated code matches runtime.
val protobufVersion = "4.36.2"
val grpcVersion = "1.84.1"

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:$protobufVersion"
    }
    plugins {
        id("grpc") {
            artifact = "io.grpc:protoc-gen-grpc-java:$grpcVersion"
        }
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-parameters")
}

tasks.test {
    // Process tests launch the exact packaged worker in Linux containers for real TERM/KILL proofs.
    dependsOn(tasks.bootJar)
    useJUnitPlatform()
    // Keep test runs independent of a developer's local .env and shell.
    environment("PLATFORM_ENV_FILE", layout.buildDirectory.file("no-env-file").get().asFile.absolutePath)
    // The contract test starts the real Node stub from here (skipped when node/npm ci is missing).
    systemProperty("ai.stub.dir", providers.gradleProperty("aiStubDir").getOrElse(file("../../stubs/ai-stub").absolutePath))
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

tasks.bootJar {
    archiveFileName = "platform.jar"
}

tasks.jar {
    enabled = false
}
