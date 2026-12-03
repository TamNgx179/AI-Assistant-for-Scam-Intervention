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
 */
public record SignalsDto(
        @NotNull @Min(0) @Max(3_600_000) Long msFromOpenToConfirm,
        @NotNull Boolean accountPasted,
        @NotNull @Min(0) @Max(100) Integer backgroundCount,
        @NotNull @Min(0) @Max(20) Integer confirmAttempts,
        Boolean callActive,
        Boolean screenCaptured) {
}
