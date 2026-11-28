package com.scamintervention.platform.it;

import java.lang.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        TestProperties.POSTGRES_PASSWORD,TestProperties.REDIS_PASSWORD,TestProperties.RABBITMQ_PASSWORD,TestProperties.JWT_SECRET,
        "spring.flyway.enabled=true","app.worker.jobs-enabled=false","app.worker.retry-delay=50ms",
        "app.worker.consumers=2"})
@ActiveProfiles("worker")
@Import(TestcontainersConfiguration.class)
public @interface WorkerIntegrationTest { }
