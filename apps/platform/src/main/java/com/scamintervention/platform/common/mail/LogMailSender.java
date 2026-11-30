package com.scamintervention.platform.common.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Development sink. Records delivery status without exposing email content or recovery codes. */
public class LogMailSender implements MailSender {

    private static final Logger log = LoggerFactory.getLogger(LogMailSender.class);

    @Override
    public void send(OutgoingMail mail) {
        log.info("mail_suppressed provider=log");
    }
}
