package com.scamintervention.platform.features.transfer;

import com.scamintervention.platform.config.VerificationProperties;
import com.scamintervention.platform.features.transfer.dto.InterventionResponse;
import com.scamintervention.platform.features.transfer.schema.InterventionRepository;
import com.scamintervention.platform.features.transfer.schema.ManualReviewRepository;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.features.auth.AccountDirectory;
import com.scamintervention.platform.features.transfer.TransferTypes.Direction;
import com.scamintervention.platform.features.transfer.TransferTypes.Status;
import com.scamintervention.platform.features.transfer.dto.TransferPage;
import com.scamintervention.platform.features.transfer.dto.TransferResponse;
import com.scamintervention.platform.features.transfer.schema.TransferEntity;
import com.scamintervention.platform.features.transfer.schema.TransferRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What each party may see (P12 rule 17): the sender sees everything of their transfer; the
 * recipient sees a transfer only once it is RELEASED, without lane or hold details; anyone else
 * gets 404, as if it did not exist.
 */
@Component
@Profile("api")
class TransferViews {

    static final int DEFAULT_LIMIT = 20;
    static final int MAX_LIMIT = 50;

    private final TransferRepository transfers;
    private final AccountDirectory accounts;
    private final InterventionRepository interventions;
    private final VerificationProperties.Dialogue policy;
    private final ManualReviewRepository reviews;

    TransferViews(TransferRepository transfers, AccountDirectory accounts,
            InterventionRepository interventions,
            VerificationProperties properties, ManualReviewRepository reviews) {
        this.transfers = transfers;
        this.accounts = accounts;
        this.interventions = interventions;
        this.policy = properties.transfer();
        this.reviews = reviews;
    }

    @Transactional(readOnly = true)
    TransferResponse get(UUID transferId, UUID viewer) {
        TransferEntity transfer = transfers.findById(transferId).filter(t -> visibleTo(t, viewer))
                .orElseThrow(TransferViews::notFound);
        return of(transfer, viewer);
    }

    @Transactional(readOnly = true)
    TransferPage history(UUID viewer, String cursor, Integer limit) {
        return history(viewer, null, cursor, limit);
    }

    /**
     * {@code peer} (an account number) narrows the history to transfers between the viewer and that
     * account (P18 chat thread and per-pair history), with the same visibility rules.
     */
    @Transactional(readOnly = true)
    TransferPage history(UUID viewer, String peer, String cursor, Integer limit) {
        UUID peerId = null;
        if (peer != null && !peer.isBlank()) {
            peerId = switch (accounts.find(peer)) {
                case AccountDirectory.Lookup.Found found -> found.account().id();
                case AccountDirectory.Lookup.NotFound notFound -> null;
                case AccountDirectory.Lookup.Invalid invalid -> throw new ApiException(HttpStatus.BAD_REQUEST,
                        "LOOKUP_QUERY_INVALID", "peer must be a username or a 10-digit account number.");
            };
            if (peerId == null) {
                return new TransferPage(List.of(), null);
            }
        }
        int size = limit == null ? DEFAULT_LIMIT : limit;
        if (size < 1 || size > MAX_LIMIT) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "LIMIT_OUT_OF_RANGE", "limit must be between 1 and 50.");
        }
        Instant beforeAt = null;
        UUID beforeId = null;
        if (cursor != null && !cursor.isBlank()) {
            try {
                String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", 2);
                beforeAt = Instant.parse(parts[0]);
                beforeId = UUID.fromString(parts[1]);
            } catch (RuntimeException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "CURSOR_INVALID", "The cursor is not valid.");
            }
        }
        List<TransferEntity> rows = peerId == null ? transfers.history(viewer, beforeAt, beforeId, size + 1)
                : transfers.historyWith(viewer, peerId, beforeAt, beforeId, size + 1);
        boolean more = rows.size() > size;
        List<TransferEntity> page = more ? rows.subList(0, size) : rows;
        Map<UUID, AccountDirectory.Account> parties = parties(page);
        List<TransferResponse> items = new ArrayList<>(page.size());
        for (TransferEntity transfer : page) {
            items.add(view(transfer, viewer, parties));
        }
        String next = null;
        if (more) {
            TransferEntity last = page.get(page.size() - 1);
            next = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    (last.getCreatedAt() + "|" + last.getId()).getBytes(StandardCharsets.UTF_8));
        }
        return new TransferPage(items, next);
    }

    TransferResponse of(TransferEntity transfer, UUID viewer) {
        return view(transfer, viewer, parties(List.of(transfer)));
    }

    private Map<UUID, AccountDirectory.Account> parties(List<TransferEntity> transfers) {
        Set<UUID> ids = new HashSet<>();
        for (TransferEntity transfer : transfers) {
            if (transfer.getUserId() != null) {
                ids.add(transfer.getUserId());
            }
            if (transfer.getRecipientId() != null) {
                ids.add(transfer.getRecipientId());
            }
        }
        return accounts.findAll(ids);
    }

    private TransferResponse view(TransferEntity t, UUID viewer, Map<UUID, AccountDirectory.Account> parties) {
        boolean sender = viewer.equals(t.getUserId());
        TransferResponse.Party counterparty;
        if (sender) {
            AccountDirectory.Account recipient = t.getRecipientId() == null ? null : parties.get(t.getRecipientId());
            counterparty = new TransferResponse.Party(t.getRecipientAccountNumber(),
                    recipient == null ? null : recipient.username(), recipient == null ? null : recipient.avatarUrl());
        } else {
            AccountDirectory.Account from = t.getUserId() == null ? null : parties.get(t.getUserId());
            counterparty = from == null ? new TransferResponse.Party(null, null, null)
                    : new TransferResponse.Party(from.accountNumber(), from.username(), from.avatarUrl());
        }
        TransferResponse.Hold hold = sender && t.getStatus() == Status.HELD
                ? new TransferResponse.Hold(t.getHoldReason().name(), t.getHoldMode().name(), t.getFirstQuestion(),
                        t.getExpiresAt())
                : null;
        return new TransferResponse(t.getId(), sender ? Direction.OUT.name() : Direction.IN.name(), t.getStatus().name(),
                sender ? t.getLane().name() : null, t.getAmountMinor(), t.getNote(), counterparty, hold, t.getCreatedAt(),
                t.getReleasedAt(), t.getVersion(), null, sender ? intervention(t) : null);
    }

    InterventionResponse intervention(TransferEntity transfer) {
        var state = interventions.state(transfer.getId());
        if (state == null) return null;
        var turn = interventions.turn(transfer.getId(), state.seq());
        Instant releasableAt = "SCRIPTED_DONE".equals(state.closeReason())
                ? transfer.getDecidedAt().plus(policy.scriptedReleaseDelay()) : null;
        boolean eligible = "CLOSED".equals(state.status()) && ("RELEASE_OK".equals(state.recommendation())
                || (releasableAt != null && !Instant.now().isBefore(releasableAt)));
        boolean canRelease = transfer.getStatus() == Status.HELD && Instant.now().isBefore(transfer.getExpiresAt())
                && (eligible || reviews.approved(transfer.getId(), transfer.getVersion(), Instant.now()));
        var question = "OPEN".equals(state.status())
                ? new InterventionResponse.Turn(turn.seq(), turn.question()) : null;
        // The open turn is the current question (turn); every answered turn before it is history.
        int through = "OPEN".equals(state.status()) ? state.seq() - 1 : state.seq();
        var turns = interventions.answered(transfer.getId(), through).stream()
                .map(past -> new InterventionResponse.Answered(past.turnSeq(), past.question(), past.answer()))
                .toList();
        return new InterventionResponse(state.status(), state.mode(),
                question, state.recommendation(), canRelease, releasableAt, turns);
    }

    private static boolean visibleTo(TransferEntity transfer, UUID viewer) {
        return viewer.equals(transfer.getUserId())
                || (viewer.equals(transfer.getRecipientId()) && transfer.getStatus() == Status.RELEASED);
    }

    static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "TRANSFER_NOT_FOUND", "There is no such transfer.");
    }
}
