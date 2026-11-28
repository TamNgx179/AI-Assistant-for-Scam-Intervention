package com.scamintervention.platform.features.review;

import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.features.transfer.ManualTransferReview;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("api")
@RequestMapping("/v1/review/transfers")
@PreAuthorize("hasRole('ADMIN')")
class ManualReviewController {
    private final ManualTransferReview reviews;
    ManualReviewController(ManualTransferReview reviews) { this.reviews=reviews; }
    record Command(@NotNull UUID commandId,@NotNull @Min(0) Long expectedVersion,UUID expectedDecisionId,
            @NotNull @Pattern(regexp="APPROVE|CANCEL") String action,@NotBlank @Size(min=10,max=500) String reason) {
        @Override public String toString() { return "ManualReviewCommand[redacted]"; }
    }
    @PostMapping("/{id}/decisions")
    ResponseEntity<ManualTransferReview.Decision> decide(@PathVariable UUID id,@Valid @RequestBody Command command,CurrentUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.decide(user.id(),id,
                command.commandId(),command.expectedVersion(),command.expectedDecisionId(),command.action(),command.reason()));
    }
}
