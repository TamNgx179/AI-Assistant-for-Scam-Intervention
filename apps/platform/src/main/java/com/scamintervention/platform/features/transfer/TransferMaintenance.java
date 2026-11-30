package com.scamintervention.platform.features.transfer;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.scamintervention.platform.config.AppProperties;
import com.scamintervention.platform.features.notification.NotificationPublisher;
import com.scamintervention.platform.features.notification.NotificationType;
import com.scamintervention.platform.features.transfer.schema.InterventionRepository;
import com.scamintervention.platform.features.transfer.schema.TransferRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Internal feature port. No user-facing route can invoke maintenance commands. */
@Service
public class TransferMaintenance {
    private final TransferRepository transfers;
    private final InterventionRepository interventions;
    private final TransferEvents events;
    private final NotificationPublisher notifications;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final AppProperties properties;

    TransferMaintenance(TransferRepository transfers, InterventionRepository interventions, TransferEvents events,
            NotificationPublisher notifications, JdbcTemplate jdbc, TransactionTemplate transaction, AppProperties properties) {
        this.transfers = transfers;
        this.interventions = interventions;
        this.events = events;
        this.notifications = notifications;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transaction.getTransactionManager());
        this.transaction.setTimeout(3);
        this.properties = properties;
    }

    public List<UUID> expiryCandidates(Instant now) {
        return jdbc.query("select id from transfer where status='HELD' and expires_at <= ? order by expires_at,id limit 100",
                (rs,n) -> rs.getObject(1, UUID.class), Timestamp.from(now));
    }

    public List<UUID> reminderCandidates(Instant now) {
        return jdbc.query("""
                select t.id from transfer t join intervention i on i.transfer_id=t.id
                where t.status='HELD' and t.expires_at > ? and t.expires_at <= ?
                and i.expiry_warning_queued_at is null order by t.expires_at,t.id limit 100
                """, (rs,n) -> rs.getObject(1,UUID.class), Timestamp.from(now), Timestamp.from(now.plusSeconds(120)));
    }

    public List<UUID> staleCandidates(Instant now) {
        return jdbc.query("select id from transfer where status='ASSESSING' and created_at < ? order by created_at,id limit 100",
                (rs,n) -> rs.getObject(1,UUID.class), Timestamp.from(now.minusSeconds(30)));
    }

    public long openHolds() {
        return jdbc.queryForObject("select count(*) from transfer where status='HELD'", Long.class);
    }

    public boolean expire(UUID id, Instant now) {
        return Boolean.TRUE.equals(transaction.execute(tx -> {
            boundedLockWait();
            var row = transfers.lockById(id).orElse(null);
            if (row == null || row.getStatus() != TransferTypes.Status.HELD || now.isBefore(row.getExpiresAt())) return false;
            TransferStateMachine.check(row.getStatus(), TransferTypes.Status.EXPIRED);
            row.finish(TransferTypes.Status.EXPIRED, now);
            transfers.saveAndFlush(row);
            var state = interventions.state(id);
            if (state != null && "OPEN".equals(state.status())) {
                interventions.close(id, state.mode(), state.recommendation(), "TRANSFER_FINAL", state.scriptedAnswered(), now);
                events.interventionClosed(row, now);
            }
            events.decided(row, now);
            return true;
        }));
    }

    public boolean remind(UUID id, Instant now) {
        return Boolean.TRUE.equals(transaction.execute(tx -> {
            boundedLockWait();
            var row = transfers.lockById(id).orElse(null);
            if (row == null || row.getStatus() != TransferTypes.Status.HELD || row.getUserId() == null
                    || !now.isBefore(row.getExpiresAt()) || row.getExpiresAt().isAfter(now.plusSeconds(120))) return false;
            int changed = jdbc.update("""
                    update intervention set expiry_warning_queued_at=?
                    where transfer_id=? and expiry_warning_queued_at is null
                    """, Timestamp.from(now), id);
            if (changed == 0) return false;
            notifications.publish(row.getUserId(), NotificationType.TRANSFER_EXPIRING,
                    java.util.Map.of("transferId", row.getId().toString()));
            return true;
        }));
    }

    public boolean recover(UUID id, Instant now) {
        return Boolean.TRUE.equals(transaction.execute(tx -> {
            boundedLockWait();
            var row = transfers.lockById(id).orElse(null);
            if (row == null || row.getStatus() != TransferTypes.Status.ASSESSING
                    || !row.getCreatedAt().isBefore(now.minusSeconds(30))) return false;
            TransferStateMachine.check(row.getStatus(), TransferTypes.Status.HELD);
            row.decide(TransferTypes.Status.HELD, null, TransferTypes.HoldReason.AI_UNAVAILABLE,
                    TransferTypes.HoldMode.SCRIPTED, ScriptedQuestions.FIRST,
                    now.plus(properties.transfer().holdTtl()), now);
            transfers.saveAndFlush(row);
            interventions.open(row);
            events.decided(row, now);
            return true;
        }));
    }

    private void boundedLockWait() {
        jdbc.execute("SET LOCAL lock_timeout = '200ms'");
        jdbc.execute("SET LOCAL statement_timeout = '2s'");
    }
}
