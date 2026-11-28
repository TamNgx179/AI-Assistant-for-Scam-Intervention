package com.scamintervention.platform.features.notification;

import java.nio.file.Path;

import com.scamintervention.platform.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import tools.jackson.databind.json.JsonMapper;

/** Picks the push adapter from {@code app.push.provider} (validated by StartupChecks). Worker only. */
@Configuration(proxyBeanMethods = false)
@Profile("worker")
class PushConfig {

    private static final Logger log = LoggerFactory.getLogger(PushConfig.class);

    @Bean
    PushSender pushSender(AppProperties properties, JsonMapper json) {
        AppProperties.Push push = properties.push();
        if ("fcm".equals(push.provider())) {
            log.info("Push provider: fcm project={} validateOnly={}", push.firebaseProjectId(), push.fcmValidateOnly());
            return new FcmPushSender(push.fcmBaseUrl(), push.firebaseProjectId(),
                    FcmPushSender.serviceAccount(Path.of(push.serviceAccountFile().trim())), push.requestTimeout(),
                    push.fcmValidateOnly(), json);
        }
        log.warn("Push provider: log. Pushes are written to the log and NOT sent; use PUSH_PROVIDER=fcm outside development.");
        return new LogPushSender();
    }
}
