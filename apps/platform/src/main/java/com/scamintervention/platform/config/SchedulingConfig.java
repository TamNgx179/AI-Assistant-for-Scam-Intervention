package com.scamintervention.platform.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on {@code @Scheduled} (the api's outbox publisher; later the worker's jobs). */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class SchedulingConfig {
}
