package com.scamintervention.platform.features.review;

import java.util.List;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.features.transfer.TransferAppeals;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("api")
@RequestMapping("/v1/review")
@PreAuthorize("hasAnyRole('REVIEWER','ADMIN')")
class ReviewAppealController {
    private final TransferAppeals appeals;
    ReviewAppealController(TransferAppeals appeals) { this.appeals=appeals; }
    record Decision(@NotNull UUID appealId,@NotNull @Min(0) Long expectedVersion,
            @NotNull @Pattern(regexp="APPROVE|CANCEL|REJECT") String action,@NotBlank @Size(min=10,max=500) String reason) {
        @Override public String toString() { return "AppealDecision[redacted]"; }
    }
    @GetMapping("/appeals")
    ResponseEntity<List<TransferAppeals.Appeal>> list(@RequestParam(defaultValue="PENDING") String status,
            @RequestParam(defaultValue="50") int limit) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(appeals.inbox(status,limit));
    }
    @PostMapping("/transfers/{id}/appeal/decision")
    @PreAuthorize("hasRole('ADMIN')")
    ResponseEntity<TransferAppeals.Appeal> decide(@PathVariable UUID id,@Valid @RequestBody Decision request,CurrentUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                appeals.decide(user.id(),id,request.appealId(),request.expectedVersion(),request.action(),request.reason()));
    }
}
