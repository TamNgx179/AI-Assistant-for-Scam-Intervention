package com.scamintervention.platform.common.mail;

/** Outgoing transactional mail. Implementations throw {@link MailSendException} on failure. */
public interface MailSender {

    void send(OutgoingMail mail);

    /** One message; {@code to} is a single normalised address. */
    record OutgoingMail(String to, String subject, String text, String html) {
        @Override
        public String toString() {
            return "OutgoingMail[subject=" + subject + "]";
        }
    }

    class MailSendException extends RuntimeException {
        public MailSendException(String message) {
            super(message);
        }

        public MailSendException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
