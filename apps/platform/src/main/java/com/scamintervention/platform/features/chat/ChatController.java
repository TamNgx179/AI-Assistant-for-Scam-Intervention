package com.scamintervention.platform.features.chat;

import java.time.Duration;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.features.chat.dto.ChatDtos.ConversationPage;
import com.scamintervention.platform.features.chat.dto.ChatDtos.ConversationResponse;
import com.scamintervention.platform.features.chat.dto.ChatDtos.MessagePage;
import com.scamintervention.platform.features.chat.dto.ChatDtos.MessageResponse;
import com.scamintervention.platform.features.chat.dto.ChatDtos.ReadRequest;
import com.scamintervention.platform.features.chat.dto.ChatDtos.ReportRequest;
import com.scamintervention.platform.features.chat.dto.ChatDtos.ScanRequest;
import com.scamintervention.platform.features.chat.dto.ChatDtos.ScanSettings;
import com.scamintervention.platform.features.chat.dto.ChatDtos.SendRequest;
import com.scamintervention.platform.features.chat.dto.ChatDtos.StartRequest;

import jakarta.validation.Valid;

/** 1-1 chat (P18): {@code /v1/conversations}, chat images and the caller's scan setting. USER only. */
@RestController
@Profile("api")
@PreAuthorize("hasRole('USER')")
class ChatController {

    private final ChatService chat;

    ChatController(ChatService chat) {
        this.chat = chat;
    }

    @PostMapping("/v1/conversations")
    ConversationResponse start(@Valid @RequestBody StartRequest request, CurrentUser user) {
        return chat.start(user.id(), request.recipient());
    }

    @GetMapping("/v1/conversations")
    ConversationPage list(@RequestParam(required = false) String cursor, CurrentUser user) {
        return chat.list(user.id(), cursor);
    }

    @GetMapping("/v1/conversations/{id}")
    ConversationResponse get(@PathVariable UUID id, CurrentUser user) {
        return chat.view(user.id(), id);
    }

    @GetMapping("/v1/conversations/{id}/messages")
    MessagePage messages(@PathVariable UUID id, @RequestParam(required = false) Long before,
            @RequestParam(required = false) Long after, @RequestParam(required = false) Integer limit, CurrentUser user) {
        return chat.messages(user.id(), id, before, after, limit);
    }

    /** 201 for a new message, 200 for a retry with the same clientMessageId. */
    @PostMapping("/v1/conversations/{id}/messages")
    ResponseEntity<MessageResponse> send(@PathVariable UUID id, @Valid @RequestBody SendRequest request, CurrentUser user) {
        ChatService.Sent sent = chat.send(user.id(), id, request);
        return ResponseEntity.status(sent.created() ? HttpStatus.CREATED : HttpStatus.OK).body(sent.message());
    }

    @PutMapping("/v1/conversations/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@PathVariable UUID id, @Valid @RequestBody ReadRequest request, CurrentUser user) {
        chat.read(user.id(), id, request.seq());
    }

    @PostMapping("/v1/conversations/{id}/block")
    ConversationResponse block(@PathVariable UUID id, CurrentUser user) {
        return chat.block(user.id(), id, true);
    }

    @DeleteMapping("/v1/conversations/{id}/block")
    ConversationResponse unblock(@PathVariable UUID id, CurrentUser user) {
        return chat.block(user.id(), id, false);
    }

    @PostMapping("/v1/conversations/{id}/report")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void report(@PathVariable UUID id, @Valid @RequestBody ReportRequest request, CurrentUser user) {
        chat.report(user.id(), id, request.reason(), request.messageId());
    }

    /** Members only; the URL is immutable (a message never changes), so it may be cached privately. */
    @GetMapping("/v1/chat/images/{messageId}")
    ResponseEntity<byte[]> image(@PathVariable UUID messageId, CurrentUser user) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePrivate())
                .body(chat.image(user.id(), messageId).jpeg());
    }

    @GetMapping("/v1/me/chat-scan")
    ScanSettings scan(CurrentUser user) {
        return chat.scanSettings(user.id());
    }

    @PutMapping("/v1/me/chat-scan")
    ScanSettings setScan(@Valid @RequestBody ScanRequest request, CurrentUser user) {
        return chat.setScan(user.id(), request.enabled());
    }

    @PostMapping("/v1/me/chat-scan/notice")
    ScanSettings notice(CurrentUser user) {
        return chat.noticeSeen(user.id());
    }
}
