package com.scamintervention.platform.features.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.transfer.TransferTypes.Lane;
import com.scamintervention.platform.features.transfer.TransferTypes.Status;
import com.scamintervention.platform.features.transfer.dto.SignalsDto;
import org.junit.jupiter.api.Test;

/** docs/spec.md rules 4, 5 and 7 with the application.yml thresholds. */
class RiskRulesTest {

    static final AppProperties.Transfer CONFIG = new AppProperties.Transfer(1_000, 50_000_000, Duration.ofMinutes(15), 10,
            Duration.ofHours(24), 30, Duration.ofHours(1), 5_000, 2, 3, 3.0, 1.5, 0.8);
    static final SignalsDto CALM = new SignalsDto(20_000L, false, 0, 1, null, null);

    @Test
    void aNewRecipientUnderPressureIsRedButWithoutPressureIsGrey() {
        assertThat(RiskRules.evaluate(true, 100_000, null, new SignalsDto(20_000L, true, 0, 1, null, null), CONFIG).lane()).isEqualTo(Lane.RED);
        assertThat(RiskRules.evaluate(true, 100_000, null, new SignalsDto(4_999L, false, 0, 1, null, null), CONFIG).lane()).isEqualTo(Lane.RED);
        assertThat(RiskRules.evaluate(true, 100_000, null, new SignalsDto(20_000L, false, 2, 1, null, null), CONFIG).lane()).isEqualTo(Lane.RED);
        assertThat(RiskRules.evaluate(true, 100_000, null, CALM, CONFIG).lane()).isEqualTo(Lane.GREY);
    }

    @Test
    void aFamiliarRecipientIsGreenOnlyWithinTheBaseline() {
        assertThat(RiskRules.evaluate(false, 150_000, 100_000.0, CALM, CONFIG).lane()).isEqualTo(Lane.GREEN);
        assertThat(RiskRules.evaluate(false, 150_001, 100_000.0, CALM, CONFIG).lane()).isEqualTo(Lane.GREY);
        assertThat(RiskRules.evaluate(false, 100_000, null, CALM, CONFIG).lane()).as("no baseline yet").isEqualTo(Lane.GREY);
        // Pressure signals alone do not hold a familiar recipient...
        assertThat(RiskRules.evaluate(false, 100_000, 100_000.0, new SignalsDto(1_000L, true, 5, 1, null, null), CONFIG).lane())
                .isEqualTo(Lane.GREEN);
        // ... but an amount far above the baseline or repeated confirms do.
        assertThat(RiskRules.evaluate(false, 300_001, 100_000.0, CALM, CONFIG).fired()).containsExactly("AMOUNT_ABOVE_BASELINE");
        assertThat(RiskRules.evaluate(false, 100_000, 100_000.0, new SignalsDto(20_000L, false, 0, 3, null, null), CONFIG).fired())
                .containsExactly("REPEATED_CONFIRM");
    }

    @Test
    void onlyTheDocumentedStatusChangesAreAllowed() {
        assertThat(TransferStateMachine.allowed(Status.ASSESSING, Status.RELEASED)).isTrue();
        assertThat(TransferStateMachine.allowed(Status.ASSESSING, Status.HELD)).isTrue();
        assertThat(TransferStateMachine.allowed(Status.HELD, Status.CANCELLED)).isTrue();
        assertThat(TransferStateMachine.allowed(Status.HELD, Status.EXPIRED)).isTrue();
        assertThat(TransferStateMachine.allowed(Status.ASSESSING, Status.CANCELLED)).isFalse();
        for (Status end : new Status[] {Status.RELEASED, Status.CANCELLED, Status.EXPIRED}) {
            for (Status next : Status.values()) {
                assertThat(TransferStateMachine.allowed(end, next)).as(end + " -> " + next).isFalse();
            }
        }
        assertThatThrownBy(() -> TransferStateMachine.check(Status.RELEASED, Status.HELD))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("TRANSFER_STATE_CONFLICT"));
    }
}
