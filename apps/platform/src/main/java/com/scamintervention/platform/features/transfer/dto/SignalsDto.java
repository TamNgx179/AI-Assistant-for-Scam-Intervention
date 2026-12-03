package com.scamintervention.platform.features.transfer.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Behaviour captured when the user taps "confirm" (docs/spec.md rule 3). Clamped ranges; the
 * server computes "new recipient" and "amount vs baseline" itself and ignores any such field.
 * P28a: {@code callActive} and {@code screenCaptured} are what the app could observe at that
 * moment; {@code null} means unknown (permission refused, unsupported OS, older app) and never
 * counts as a risk (docs/spec.md rule 61).
 * P29 (docs/spec.md rule 72): {@code amountEdits}, {@code confirmDwellMs} (time on the review
 * screen), {@code backtracks} (back from review to amount), {@code screenSharedEarlier} (sharing
 * happened earlier in this app session) and {@code sensitiveInCall} (balance, receive QR or account
 * number opened during a call) feed RiskScorecard; {@code null} counts as 0.
 */
public record SignalsDto(
        @NotNull @Min(0) @Max(3_600_000) Long msFromOpenToConfirm,
        @NotNull Boolean accountPasted,
        @NotNull @Min(0) @Max(100) Integer backgroundCount,
        @NotNull @Min(0) @Max(20) Integer confirmAttempts,
        Boolean callActive,
        Boolean screenCaptured,
        @Min(0) @Max(100) Integer amountEdits,
        @Min(0) @Max(3_600_000) Long confirmDwellMs,
        @Min(0) @Max(50) Integer backtracks,
        Boolean screenSharedEarlier,
        Boolean sensitiveInCall) {

    /** The P28a shape: no P29 signal known. */
    public SignalsDto(Long msFromOpenToConfirm, Boolean accountPasted, Integer backgroundCount, Integer confirmAttempts,
            Boolean callActive, Boolean screenCaptured) {
        this(msFromOpenToConfirm, accountPasted, backgroundCount, confirmAttempts, callActive, screenCaptured,
                null, null, null, null, null);
    }
}
