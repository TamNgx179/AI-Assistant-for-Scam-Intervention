package com.scamintervention.platform.features.transfer;

import java.util.UUID;

import jakarta.validation.Valid;

import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.features.transfer.dto.CreateTransferRequest;
import com.scamintervention.platform.features.transfer.dto.TransferPage;
import com.scamintervention.platform.features.transfer.dto.TransferResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code /v1/transfers}: create (201 new, 200 replay of the same Idempotency-Key), read, history. USER only. */
@RestController
@Profile("api")
@RequestMapping("/v1/transfers")
@PreAuthorize("hasRole('USER')")
class TransferController {

    static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

    private final TransferService transfers;
    private final TransferViews views;

    TransferController(TransferService transfers, TransferViews views) {
        this.transfers = transfers;
        this.views = views;
    }

    @PostMapping
    ResponseEntity<TransferResponse> create(@RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String key,
            @Valid @RequestBody CreateTransferRequest request, CurrentUser user) {
        TransferService.Created created = transfers.create(user.id(), key, request);
        return ResponseEntity.status(created.fresh() ? HttpStatus.CREATED : HttpStatus.OK).body(created.body());
    }

    @GetMapping("/{id}")
    TransferResponse get(@PathVariable UUID id, CurrentUser user) {
        return views.get(id, user.id());
    }

    @GetMapping
    TransferPage history(@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit,
            CurrentUser user) {
        return views.history(user.id(), cursor, limit);
    }
}
