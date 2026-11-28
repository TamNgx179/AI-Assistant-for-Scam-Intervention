package com.scamintervention.platform.features.session;

import java.util.UUID;

import jakarta.validation.Valid;

import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.features.session.dto.SessionResponses;
import com.scamintervention.platform.features.session.dto.SignalBatchRequest;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** {@code /v1/sessions}: open (201) and send signal batches (202). USER only. */
@RestController
@Profile("api")
@RequestMapping("/v1/sessions")
@PreAuthorize("hasRole('USER')")
class SessionController {

    private final SessionService sessions;

    SessionController(SessionService sessions) {
        this.sessions = sessions;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    SessionResponses.Opened open(CurrentUser user) {
        return sessions.open(user.id());
    }

    @PostMapping("/{id}/signals")
    @ResponseStatus(HttpStatus.ACCEPTED)
    SessionResponses.Signalled signal(@PathVariable UUID id, @Valid @RequestBody SignalBatchRequest request, CurrentUser user) {
        return sessions.signal(user.id(), id, request);
    }
}