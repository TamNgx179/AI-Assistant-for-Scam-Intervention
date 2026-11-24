package com.scamintervention.platform.it;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/** Full api-role context on random ports against real containers; shared by all api ITs. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            TestProperties.POSTGRES_PASSWORD,
            TestProperties.REDIS_PASSWORD,
            TestProperties.RABBITMQ_PASSWORD,
            TestProperties.JWT_SECRET,
            TestProperties.REVIEWER_PHONE,
            TestProperties.REVIEWER_PASSWORD,
            TestProperties.RELAXED_REGISTER,
            TestProperties.RELAXED_LOGIN_IP,
            TestProperties.RELAXED_LOGIN_PHONE,
            TestProperties.RELAXED_REFRESH,
            TestProperties.RANDOM_MANAGEMENT_PORT
        })
@ActiveProfiles("api")
@Import({TestcontainersConfiguration.class, ProbeController.class})
public @interface ApiIntegrationTest {
}
