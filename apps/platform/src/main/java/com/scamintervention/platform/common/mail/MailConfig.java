package com.scamintervention.platform.common.mail;

import com.scamintervention.platform.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Picks the mail adapter from {@code app.mail.provider} (validated by StartupChecks). */
@Configuration(proxyBeanMethods = false)
@Profile("api")
class MailConfig {

    private static final Logger log = LoggerFactory.getLogger(MailConfig.class);
    static final String SENDER_NAME = "Fraud Detection";

    @Bean
    MailSender mailSender(AppProperties properties) {
        AppProperties.Mail mail = properties.mail();
        if ("brevo".equals(mail.provider())) {
            log.info("Mail provider: brevo");
            return new BrevoMailSender(mail.brevoBaseUrl(), mail.brevoApiKey(), mail.from(), SENDER_NAME);
        }
        log.warn("Mail provider: log. Mail is written to the log and NOT sent; use MAIL_PROVIDER=brevo outside development.");
        return new LogMailSender();
    }
}
