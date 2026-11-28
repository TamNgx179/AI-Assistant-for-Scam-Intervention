package com.scamintervention.platform.it;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.scamintervention.platform.common.mail.MailSender;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Stands in for the real mail adapter at the outbound boundary only (the test does not own Brevo):
 * keeps every message so a test can read the code a user would have received.
 */
@TestConfiguration(proxyBeanMethods = false)
public class CapturingMailSender implements MailSender {

    private static final Pattern CODE = Pattern.compile("\\b(\\d{6})\\b");

    private final List<OutgoingMail> sent = new CopyOnWriteArrayList<>();

    @Bean
    @Primary
    CapturingMailSender capturingMailSender() {
        return this;
    }

    @Override
    public void send(OutgoingMail mail) {
        sent.add(mail);
    }

    public List<OutgoingMail> sentTo(String email) {
        return sent.stream().filter(mail -> mail.to().equals(email)).toList();
    }

    /** Waits for the background sender and returns the newest code mailed to {@code email}. */
    public String awaitCode(String email, int expectedCount) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            List<OutgoingMail> mails = sentTo(email);
            if (mails.size() >= expectedCount) {
                Matcher matcher = CODE.matcher(mails.get(mails.size() - 1).text());
                if (matcher.find()) {
                    return matcher.group(1);
                }
                throw new AssertionError("mail without a 6-digit code");
            }
            pause(50);
        }
        throw new AssertionError("expected " + expectedCount + " mail(s) to " + email + ", got " + sentTo(email).size());
    }

    /** Gives the background sender time to (not) send; used when no mail is expected. */
    public Optional<OutgoingMail> lastAfterQuietPeriod(String email) {
        pause(1_000);
        List<OutgoingMail> mails = sentTo(email);
        return mails.isEmpty() ? Optional.empty() : Optional.of(mails.get(mails.size() - 1));
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
