package com.scamintervention.platform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * One codebase, two process roles. Start with exactly one of the {@code api} or
 * {@code worker} Spring profiles; {@link StartupChecks} refuses anything else, and a missing
 * password, before any bean is created.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class PlatformApplication {

    public static void main(String[] args) {
        application().run(args);
    }

    static SpringApplication application() {
        SpringApplication application = new SpringApplication(PlatformApplication.class);
        application.addListeners(new StartupChecks());
        return application;
    }
}
