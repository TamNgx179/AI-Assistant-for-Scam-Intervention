package com.scamintervention.platform.features.review;

import java.time.Instant;
import java.util.UUID;
import com.scamintervention.platform.features.review.schema.ProjectionStore;
import com.scamintervention.platform.features.transfer.TransferSnapshots;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.dao.TransientDataAccessResourceException;

/** One database transaction owns both the idempotency claim and the projection. */
@Service
public class ReviewProjection {
    private final TransferSnapshots snapshots;
    private final ProjectionStore store;
    private final TransactionTemplate transaction;

    ReviewProjection(TransferSnapshots snapshots, ProjectionStore store, TransactionTemplate transaction) {
        this.snapshots = snapshots;
        this.store = store;
        this.transaction = new TransactionTemplate(transaction.getTransactionManager());
        this.transaction.setTimeout(3);
    }

    public void apply(UUID eventId, UUID transferId, Long eventVersion, Instant occurredAt) {
        transaction.executeWithoutResult(tx -> {
            store.boundedWait();
            if (!store.claim(eventId)) return;
            var snapshot = snapshots.locked(transferId);
            if (snapshot == null || (eventVersion != null && snapshot.version() < eventVersion)) {
                throw new TransientDataAccessResourceException("Transfer snapshot is not available at event version");
            }
            store.merge(snapshot, occurredAt);
        });
    }
}
