package com.scamintervention.platform.common.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Development only: writes the whole message, code included, to the log instead of sending it. */
public class LogMailSender implements MailSender {

    private static final Logger log = LoggerFactory.getLogger(LogMailSender.class);

    @Override
    public void send(OutgoingMail mail) {
        log.info("mail_logged (MAIL_PROVIDER=log, not sent) to={} subject={}\n{}", mail.to(), mail.subject(), mail.text());
    }
}
