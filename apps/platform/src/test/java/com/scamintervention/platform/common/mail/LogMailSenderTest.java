package com.scamintervention.platform.common.mail;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class LogMailSenderTest {
    @Test void developmentSinkDoesNotExposeRecoveryCodesOrMessageContent(CapturedOutput output) {
        new LogMailSender().send(new MailSender.OutgoingMail("private-recipient@example.test", "private-subject",
                "private-body 482951", "<b>private-html 482951</b>"));
        assertThat(output.getAll()).contains("mail_suppressed provider=log")
                .doesNotContain("private-recipient", "private-subject", "private-body", "private-html", "482951");
    }
}
