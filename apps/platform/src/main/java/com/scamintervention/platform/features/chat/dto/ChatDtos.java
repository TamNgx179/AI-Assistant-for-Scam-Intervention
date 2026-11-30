package com.scamintervention.platform.features.chat.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request and response bodies of the chat API (P18). */
public final class ChatDtos {

    private ChatDtos() {
    }

    /** Start (or reopen) the chat with a username or account number. */
    public record StartRequest(@NotBlank @Size(max = 64) String recipient) {
    }

    /** The other member; null fields when that account was deleted. */
    public record Peer(String accountNumber, String username, String avatarUrl, boolean deleted) {
    }

    public record LastMessage(long seq, String kind, String preview, boolean fromMe, Instant createdAt) {
    }

    /** {@code risk}: the caller's chat risk with this peer (null when never analyzed). */
    public record ConversationResponse(UUID id, Peer peer, LastMessage lastMessage, long unread, long myReadSeq,
            long peerReadSeq, String risk, boolean blockedByMe, boolean canSend, Instant updatedAt) {
    }

    public record ConversationPage(List<ConversationResponse> items, String nextCursor) {
    }

    public record MessageResponse(UUID id, long seq, String kind, String text, String imageUrl, Integer width,
            Integer height, boolean fromMe, UUID clientMessageId, Instant createdAt) {
    }

    public record MessagePage(List<MessageResponse> items, boolean hasOlder, long peerReadSeq) {
    }

    /** TEXT needs {@code text}; IMAGE needs {@code imageBase64} (JPEG or PNG, re-encoded by the server). */
    public record SendRequest(@NotNull UUID clientMessageId, @NotBlank @Size(max = 8) String kind,
            @Size(max = 2000) String text, @Size(max = 7_000_000) String imageBase64) {
    }

    public record ReadRequest(@NotNull Long seq) {
    }

    public record ReportRequest(@NotBlank @Size(min = 3, max = 500) String reason, UUID messageId) {
    }

    public record ScanSettings(boolean enabled, boolean noticeSeen) {
    }

    public record ScanRequest(@NotNull Boolean enabled) {
    }
}
