package com.scamintervention.platform.features.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Development provider: writes the push to the log instead of sending it. */
final class LogPushSender implements PushSender {

    private static final Logger log = LoggerFactory.getLogger(LogPushSender.class);

    @Override
    public PushResult send(String token, Push push) {
        log.info("push_logged type={} event={} token=…{} title=\"{}\"", push.type(), push.eventId(), PushTokens.suffix(token),
                push.title());
        return new PushResult.Sent();
    }
}
