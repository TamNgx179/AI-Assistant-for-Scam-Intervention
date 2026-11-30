package com.scamintervention.platform.features.assistant;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.features.assistant.dto.AssistantDtos.AskRequest;
import com.scamintervention.platform.features.assistant.dto.AssistantDtos.ExchangeResponse;
import com.scamintervention.platform.features.assistant.dto.AssistantDtos.HistoryPage;

import jakarta.validation.Valid;

/** The caller's own chat with the safety assistant (P19), {@code /v1/assistant/messages}. USER only. */
@RestController
@Profile("api")
@PreAuthorize("hasRole('USER')")
class AssistantController {

    private final AssistantService assistant;

    AssistantController(AssistantService assistant) {
        this.assistant = assistant;
    }

    @GetMapping("/v1/assistant/messages")
    HistoryPage history(@RequestParam(required = false) Long before, @RequestParam(required = false) Integer limit,
            CurrentUser user) {
        return assistant.history(user.id(), before, limit);
    }

    /** 201 for a new question, 200 for a retry with the same clientMessageId. */
    @PostMapping("/v1/assistant/messages")
    ResponseEntity<ExchangeResponse> ask(@Valid @RequestBody AskRequest request, CurrentUser user) {
        AssistantService.Asked asked = assistant.ask(user.id(), request);
        return ResponseEntity.status(asked.created() ? HttpStatus.CREATED : HttpStatus.OK).body(asked.exchange());
    }

    @DeleteMapping("/v1/assistant/messages")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void clear(CurrentUser user) {
        assistant.clear(user.id());
    }
}
