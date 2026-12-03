package com.scamintervention.platform.features.transfer;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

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
    private final InterventionService interventions;
    private final HeldTransferService held;
    private final PrecheckAssistant precheckAssistant;

    TransferController(TransferService transfers, TransferViews views, InterventionService interventions, HeldTransferService held,
            PrecheckAssistant precheckAssistant) {
        this.transfers = transfers;
        this.views = views;
        this.interventions = interventions;
        this.held = held;
        this.precheckAssistant = precheckAssistant;
    }

    record Answer(@Min(1) int turnSeq,
            @NotBlank @Size(max = 500) String answer) {
        @Override public String toString() { return "Answer[redacted]"; }
    }
    record Release(@NotNull @Min(0) Long expectedVersion,
            @NotNull @Pattern(regexp = "[0-9]{6}") String pin) {
        @Override public String toString() { return "Release[redacted]"; }
    }
    record Cancel(@NotNull @Min(0) Long expectedVersion) { }

    @PostMapping("/{id}/answers")
    TransferResponse answer(@PathVariable UUID id, @Valid @RequestBody Answer request, CurrentUser user) {
        return interventions.answer(user.id(), id, request.turnSeq(), request.answer());
    }

    @PostMapping("/{id}/release")
    TransferResponse release(@PathVariable UUID id, @Valid @RequestBody Release request, CurrentUser user) {
        return held.release(user.id(), id, request.expectedVersion(), request.pin());
    }

    @PostMapping("/{id}/cancel")
    TransferResponse cancel(@PathVariable UUID id, @Valid @RequestBody Cancel request, CurrentUser user) {
        return held.cancel(user.id(), id, request.expectedVersion());
    }

    /** P28a, docs/spec.md rule 64: would this transfer pause before the PIN? Writes nothing. */
    @PostMapping("/precheck")
    com.scamintervention.platform.features.transfer.dto.PrecheckDtos.PrecheckResponse precheck(
            @Valid @RequestBody com.scamintervention.platform.features.transfer.dto.PrecheckDtos.PrecheckRequest request,
            CurrentUser user) {
        return transfers.precheck(user.id(), request);
    }

    /** P29, docs/spec.md rules 77-79: the assistant's check of a WARN / HIGH precheck; no body opens it. */
    @PostMapping("/precheck/{id}/assistant")
    com.scamintervention.platform.features.transfer.dto.PrecheckDtos.PrecheckChatResponse precheckAssistant(@PathVariable UUID id,
            @Valid @RequestBody(required = false) com.scamintervention.platform.features.transfer.dto.PrecheckDtos.PrecheckChatRequest request,
            CurrentUser user) {
        return precheckAssistant.ask(user.id(), id, request == null ? null : request.message(), request == null ? null : request.choice());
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
            @RequestParam(required = false) String peer, CurrentUser user) {
        return views.history(user.id(), peer, cursor, limit);
    }
}
