package com.scamintervention.platform.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import static org.assertj.core.api.Assertions.assertThat;

class WorkerPropertiesTest {
    private final ApplicationContextRunner runner=new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer()).withUserConfiguration(PropertiesConfig.class);

    @Test void boundsRejectZeroAndMoreThanTwoConsumersAndZeroRetry() {
        for(int consumers : new int[]{1,2}) {
            runner.withPropertyValues("app.worker.consumers="+consumers).run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.getBean(WorkerProperties.class).consumers()).isEqualTo(consumers);
            });
        }
        for(String setting : new String[]{"app.worker.consumers=0","app.worker.consumers=3","app.worker.retry-delay=0ms"}) {
            runner.withPropertyValues(setting).run(context -> assertThat(context).hasFailed());
        }
    }
    @Configuration(proxyBeanMethods=false)
    @EnableConfigurationProperties(WorkerProperties.class)
    static class PropertiesConfig { }
}
