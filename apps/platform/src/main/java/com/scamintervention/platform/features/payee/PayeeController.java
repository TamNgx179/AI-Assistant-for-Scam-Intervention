package com.scamintervention.platform.features.payee;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.features.payee.dto.CreatePayeeRequest;
import com.scamintervention.platform.features.payee.dto.PayeeResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** {@code /v1/payees}: the caller's own saved recipients (USER only). */
@RestController
@Profile("api")
@RequestMapping("/v1/payees")
@PreAuthorize("hasRole('USER')")
class PayeeController {

    private final PayeeService payees;

    PayeeController(PayeeService payees) {
        this.payees = payees;
    }

    @GetMapping
    List<PayeeResponse> list(CurrentUser user) {
        return payees.list(user.id());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    PayeeResponse add(@Valid @RequestBody CreatePayeeRequest request, CurrentUser user) {
        return payees.add(user.id(), request.recipient(), request.nickname());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable UUID id, CurrentUser user) {
        payees.remove(user.id(), id);
    }
}
