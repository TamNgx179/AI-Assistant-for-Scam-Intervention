package com.scamintervention.platform.features.transfer;

import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import com.scamintervention.platform.common.security.CurrentUser;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("api")
@RequestMapping("/v1/transfers/{id}/appeal")
@PreAuthorize("hasRole('USER')")
class TransferAppealController {
    private final TransferAppeals appeals;
    TransferAppealController(TransferAppeals appeals) { this.appeals=appeals; }
    record Request(@NotBlank @Size(min=10,max=500) String reason) {
        @Override public String toString() { return "AppealRequest[redacted]"; }
    }
    @PostMapping ResponseEntity<TransferAppeals.Customer> submit(@PathVariable UUID id,@Valid @RequestBody Request request,CurrentUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(appeals.submit(user.id(),id,request.reason()));
    }
    @GetMapping ResponseEntity<TransferAppeals.Customer> get(@PathVariable UUID id,CurrentUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(appeals.customer(user.id(),id));
    }
}
