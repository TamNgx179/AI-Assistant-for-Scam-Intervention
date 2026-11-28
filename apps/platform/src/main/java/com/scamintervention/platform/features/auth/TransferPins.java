package com.scamintervention.platform.features.auth;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Public auth boundary. Verification commits its failure counter before refusing a transfer. */
@Component
@Profile("api")
public class TransferPins {
    private final PinService pins;

    TransferPins(PinService pins) {
        this.pins = pins;
    }

    public void verify(UUID userId, String pin) {
        pins.verify(userId, pin);
    }
}
