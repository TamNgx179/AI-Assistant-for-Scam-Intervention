package com.scamintervention.platform.features.transfer;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.features.transfer.TransferTypes.Status;
import org.springframework.http.HttpStatus;

/**
 * The only valid status changes (docs/spec.md rule 7): ASSESSING to RELEASED or HELD; HELD to
 * RELEASED, CANCELLED or EXPIRED. RELEASED, CANCELLED and EXPIRED are final. No I/O.
 */
final class TransferStateMachine {

    private static final Map<Status, Set<Status>> ALLOWED = Map.of(
            Status.ASSESSING, EnumSet.of(Status.RELEASED, Status.HELD),
            Status.HELD, EnumSet.of(Status.RELEASED, Status.CANCELLED, Status.EXPIRED),
            Status.RELEASED, EnumSet.noneOf(Status.class),
            Status.CANCELLED, EnumSet.noneOf(Status.class),
            Status.EXPIRED, EnumSet.noneOf(Status.class));

    private TransferStateMachine() {
    }

    static boolean allowed(Status from, Status to) {
        return ALLOWED.get(from).contains(to);
    }

    static void check(Status from, Status to) {
        if (!allowed(from, to)) {
            throw new ApiException(HttpStatus.CONFLICT, "TRANSFER_STATE_CONFLICT",
                    "This transfer can no longer change from " + from + " to " + to + ".");
        }
    }
}
