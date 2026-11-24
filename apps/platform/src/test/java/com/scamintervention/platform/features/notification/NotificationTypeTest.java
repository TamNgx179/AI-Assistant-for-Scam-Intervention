package com.scamintervention.platform.features.notification;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** P6 rule 5: every notice routes to the notification queue and shows no number, email or code. */
class NotificationTypeTest {

    @Test
    void routingKeysMatchTheQueueBindingAndTextsCarryNoDigitsOrAddresses() {
        for (NotificationType type : NotificationType.values()) {
            assertThat(type.routingKey()).matches("notification\\.[a-z_]+");
            assertThat(type.title()).isNotBlank().doesNotContainPattern("\\d").doesNotContain("@");
            assertThat(type.body()).isNotBlank().doesNotContainPattern("\\d").doesNotContain("@");
        }
        assertThat(NotificationType.parse("TEST")).contains(NotificationType.TEST);
        assertThat(NotificationType.parse("test")).isEmpty();
        assertThat(NotificationType.parse(null)).isEmpty();
    }
}
