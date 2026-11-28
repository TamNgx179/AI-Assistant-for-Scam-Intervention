package com.scamintervention.platform.features.transfer;

import java.time.Instant;
import java.util.UUID;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.features.auth.TransferPins;
import com.scamintervention.platform.features.auth.Wallets;
import com.scamintervention.platform.features.transfer.TransferTypes.Status;
import com.scamintervention.platform.features.transfer.dto.TransferResponse;
import com.scamintervention.platform.features.transfer.schema.LedgerEntryEntity;
import com.scamintervention.platform.features.transfer.schema.LedgerEntryRepository;
import com.scamintervention.platform.features.transfer.schema.TransferEntity;
import com.scamintervention.platform.features.transfer.schema.TransferRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Atomic finalization of held transfers, with wallet and outbox writes in the same transaction. */
@Service
@Profile("api")
class HeldTransferService {
    private final TransferRepository transfers;
    private final LedgerEntryRepository ledger;
    private final Wallets wallets;
    private final TransferPins pins;
    private final InterventionService interventions;
    private final TransferViews views;
    private final TransferEvents events;
    private final TransferCaches caches;
    private final TransactionTemplate transaction;

    HeldTransferService(TransferRepository transfers, LedgerEntryRepository ledger, Wallets wallets,
            TransferPins pins, InterventionService interventions, TransferViews views, TransferEvents events,
            TransferCaches caches, TransactionTemplate transaction) {
        this.transfers = transfers;
        this.ledger = ledger;
        this.wallets = wallets;
        this.pins = pins;
        this.interventions = interventions;
        this.views = views;
        this.events = events;
        this.caches = caches;
        this.transaction = transaction;
    }

    TransferResponse release(UUID user, UUID id, long expectedVersion, String pin) {
        interventions.owned(id, user, false);
        pins.verify(user, pin);
        TransferResponse response = transaction.execute(tx -> {
            TransferEntity transfer = interventions.owned(id, user, true);
            if (transfer.getStatus() == Status.RELEASED) return views.of(transfer, user);
            requireHeld(transfer, expectedVersion);
            Instant now = Instant.now();
            if (!now.isBefore(transfer.getExpiresAt())) throw conflict("HOLD_EXPIRED");
            if (!views.intervention(transfer).canRelease()) {
                throw conflict("RELEASE_NOT_ALLOWED").withProperty("reason", "VERIFICATION_REQUIRED");
            }
            if (transfer.getRecipientId() == null || !wallets.canReceive(transfer.getRecipientId())) {
                throw conflict("RECIPIENT_UNAVAILABLE");
            }
            TransferStateMachine.check(transfer.getStatus(), Status.RELEASED);
            var moved = wallets.move(user, transfer.getRecipientId(), transfer.getAmountMinor())
                    .orElseThrow(() -> new ApiException(HttpStatus.UNPROCESSABLE_CONTENT,
                            "INSUFFICIENT_BALANCE", "Your balance is not enough for this transfer."));
            transfer.finish(Status.RELEASED, now);
            transfers.saveAndFlush(transfer);
            ledger.save(new LedgerEntryEntity(id, user, LedgerEntryEntity.DEBIT, transfer.getAmountMinor(),
                    moved.senderBalanceAfter(), now));
            ledger.save(new LedgerEntryEntity(id, transfer.getRecipientId(), LedgerEntryEntity.CREDIT,
                    transfer.getAmountMinor(), moved.recipientBalanceAfter(), now));
            interventions.closeForFinalTransfer(id);
            events.decided(transfer, now);
            return views.of(transfer, user).withBalance(moved.senderBalanceAfter());
        });
        caches.forgetBaseline(user);
        return response;
    }

    TransferResponse cancel(UUID user, UUID id, long expectedVersion) {
        return transaction.execute(tx -> {
            TransferEntity transfer = interventions.owned(id, user, true);
            if (transfer.getStatus() == Status.CANCELLED) return views.of(transfer, user);
            requireHeld(transfer, expectedVersion);
            TransferStateMachine.check(transfer.getStatus(), Status.CANCELLED);
            Instant now = Instant.now();
            transfer.finish(Status.CANCELLED, now);
            transfers.saveAndFlush(transfer);
            interventions.closeForFinalTransfer(id);
            events.decided(transfer, now);
            return views.of(transfer, user);
        });
    }

    private static void requireHeld(TransferEntity transfer, long expectedVersion) {
        if (transfer.getStatus() != Status.HELD) throw conflict("TRANSFER_STATE_CONFLICT");
        if (transfer.getVersion() != expectedVersion) {
            throw conflict("VERSION_CONFLICT").withProperty("currentVersion", transfer.getVersion());
        }
    }

    private static ApiException conflict(String code) {
        return new ApiException(HttpStatus.CONFLICT, code, "The held transfer cannot be finalized in its current state.");
    }
}
