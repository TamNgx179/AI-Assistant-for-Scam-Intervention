package com.scamintervention.platform.it;

import java.time.Instant;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import com.scamintervention.platform.common.outbox.OutboxRetention;
import com.scamintervention.platform.features.review.ReviewRetention;
import com.scamintervention.platform.features.transfer.TransferMaintenance;
import com.scamintervention.platform.worker.jobs.WorkerJobs;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static com.scamintervention.platform.it.WorkerFixtures.*;

@WorkerIntegrationTest
class WorkerMaintenanceIT {
    @Autowired JdbcTemplate jdbc;
    @Autowired TransferMaintenance maintenance;
    @Autowired WorkerJobs jobs;
    @Autowired TransactionTemplate transaction;
    @Autowired OutboxRetention outboxRetention;
    @Autowired ReviewRetention reviewRetention;
    @Autowired MeterRegistry meters;
    @Autowired org.springframework.context.ConfigurableApplicationContext context;
    WorkerFixtures f;
    @BeforeEach void setup() { f=new WorkerFixtures(jdbc); }

    @Test void expiresExactlyAtBoundaryAndRetainsAuditWithoutMovingMoney() {
        Instant now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        UUID id=f.transfer("HELD",now.minusSeconds(900),now,2);
        long walletTotal=f.count("select sum(balance_minor) from app_user");
        assertThat(maintenance.expire(id,now)).isTrue();
        assertThat(maintenance.expire(id,now)).isFalse();
        assertThat(f.count("select sum(balance_minor) from app_user")).isEqualTo(walletTotal);
        assertThat(f.count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
        assertThat(jdbc.queryForObject("select status from transfer where id=?",String.class,id)).isEqualTo("EXPIRED");
        assertThat(f.count("select count(*) from outbox_event where type='transfer.cancelled' and payload->>'transferId'=? and payload->'payload'->>'reason'='EXPIRED'",id.toString())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select status from intervention where transfer_id=?",String.class,id)).isEqualTo("CLOSED");
        assertThat(f.count("select count(*) from dialogue_turn where transfer_id=?",id)).isEqualTo(1);
        assertThat(f.count("select count(*) from outbox_event where payload->>'transferId'=? and status='PENDING'",id.toString())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select decided_at from transfer where id=?",java.sql.Timestamp.class,id)).isEqualTo(ts(now.minusSeconds(900)));
    }

    @Test void remindersAreTransactionalOnceAndDoNotChangeTransferVersion() throws Exception {
        Instant now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        UUID id=f.transfer("HELD",now.minusSeconds(800),now.plusSeconds(120),2);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=pool.submit(() -> maintenance.remind(id,now));
            var b=pool.submit(() -> maintenance.remind(id,now));
            assertThat(java.util.List.of(a.get(),b.get())).containsExactlyInAnyOrder(true,false);
        }
        assertThat(f.count("select version from transfer where id=?",id)).isEqualTo(2);
        UUID user=jdbc.queryForObject("select user_id from transfer where id=?",UUID.class,id);
        assertThat(f.count("select count(*) from outbox_event where type='TRANSFER_EXPIRING' and payload->>'userId'=?",user.toString())).isEqualTo(1);
        assertThat(maintenance.remind(id,now.plusSeconds(120))).isFalse();
        maintenance.expire(id,now.plusSeconds(120));
        assertThat(maintenance.remind(id,now)).isFalse();

        UUID deleted=f.transfer("HELD",now,now.plusSeconds(60),1);
        jdbc.update("delete from app_user where id=(select user_id from transfer where id=?)",deleted);
        assertThat(maintenance.remind(deleted,now)).isFalse();
        assertThat(maintenance.expire(deleted,now.plusSeconds(60))).isTrue();
    }

    @Test void reminderMarkerAndNotificationRollBackTogether() {
        Instant now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        UUID id=f.transfer("HELD",now,now.plusSeconds(60),2);
        UUID user=jdbc.queryForObject("select user_id from transfer where id=?",UUID.class,id);
        transaction.executeWithoutResult(tx -> { assertThat(maintenance.remind(id,now)).isTrue(); tx.setRollbackOnly(); });
        assertThat(f.count("select count(*) from intervention where transfer_id=? and expiry_warning_queued_at is not null",id)).isZero();
        assertThat(f.count("select count(*) from outbox_event where type='TRANSFER_EXPIRING' and payload->>'userId'=?",user.toString())).isZero();
        assertThat(maintenance.remind(id,now)).isTrue();
    }

    @Test void staleRecoveryIsStrictlyOlderThanThirtySecondsAndHasFreshTtl() {
        Instant now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        UUID id=f.transfer("ASSESSING",now.minusSeconds(30),null,0);
        assertThat(maintenance.recover(id,now)).isFalse();
        assertThat(maintenance.recover(id,now.plusMillis(1))).isTrue();
        assertThat(maintenance.recover(id,now.plusSeconds(1))).isFalse();
        assertThat(jdbc.queryForMap("select status,hold_mode,hold_reason from transfer where id=?",id))
                .containsEntry("status","HELD").containsEntry("hold_mode","SCRIPTED").containsEntry("hold_reason","AI_UNAVAILABLE");
        assertThat(jdbc.queryForObject("select expires_at from transfer where id=?",java.sql.Timestamp.class,id))
                .isEqualTo(ts(now.plusMillis(1).plusSeconds(900)));
        assertThat(f.count("select count(*) from intervention where transfer_id=?",id)).isEqualTo(1);
        assertThat(f.count("select count(*) from dialogue_turn where transfer_id=?",id)).isEqualTo(1);
        assertThat(f.count("select count(*) from outbox_event where type='transfer.held' and payload->>'transferId'=?",id.toString())).isEqualTo(1);
    }

    @Test void batchContinuesPastLockedCandidateAndDeletedCandidate() throws Exception {
        Instant now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        UUID locked=f.transfer("HELD",now.minusSeconds(1000),now.minusSeconds(100),2);
        UUID next=f.transfer("HELD",now.minusSeconds(999),now.minusSeconds(99),2);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var started=new java.util.concurrent.CountDownLatch(1);
            var release=new java.util.concurrent.CountDownLatch(1);
            var held=pool.submit(() -> transaction.executeWithoutResult(tx -> {
                jdbc.queryForObject("select version from transfer where id=? for update",Long.class,locked); started.countDown();
                try { release.await(5,java.util.concurrent.TimeUnit.SECONDS); }
                catch(InterruptedException e) { Thread.currentThread().interrupt(); }
            }));
            assertThat(started.await(3,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            jobs.expireAt(now);
            assertThat(jdbc.queryForObject("select status from transfer where id=?",String.class,next)).isEqualTo("EXPIRED");
            assertThat(jdbc.queryForObject("select status from transfer where id=?",String.class,locked)).isEqualTo("HELD");
            release.countDown();held.get();
        }
        assertThat(maintenance.expire(UUID.randomUUID(),now)).isFalse();
        assertThat(maintenance.recover(UUID.randomUUID(),now)).isFalse();
    }

    @Test void cleanupLimitsEachTableAndPreservesPendingAndBusinessRecords() {
        Instant before=Instant.now().minus(Duration.ofDays(7));
        UUID batch=UUID.randomUUID();
        jdbc.update("""
                insert into processed_event(event_id,consumer,processed_at)
                select gen_random_uuid(),?,?::timestamptz - interval '1 day' from generate_series(1,1005)
                """,batch.toString(),ts(before));
        jdbc.update("""
                insert into outbox_event(event_id,type,routing_key,payload,schema_version,status,created_at,next_attempt_at,sent_at,correlation_id)
                select gen_random_uuid(),'fixture','fixture','{}',1,'SENT',now()-interval '8 days',now(),now()-interval '8 days',?
                from generate_series(1,1005)
                """,batch.toString());
        UUID pending=UUID.randomUUID();
        jdbc.update("""
                insert into outbox_event(event_id,type,routing_key,payload,schema_version,status,created_at,next_attempt_at)
                values (?,'fixture','fixture','{}',1,'PENDING',now()-interval '9 days',now())
                """,pending);
        long transfers=f.count("select count(*) from transfer"),turns=f.count("select count(*) from dialogue_turn");
        assertThat(outboxRetention.cleanup(before)).isEqualTo(1000);
        assertThat(reviewRetention.cleanup(before)).isEqualTo(1000);
        assertThat(f.count("select count(*) from processed_event where consumer=?",batch.toString())).isEqualTo(5);
        assertThat(f.count("select count(*) from outbox_event where correlation_id=?",batch.toString())).isEqualTo(5);
        assertThat(f.count("select count(*) from outbox_event where event_id=? and status='PENDING'",pending)).isEqualTo(1);
        assertThat(f.count("select count(*) from transfer")).isEqualTo(transfers);
        assertThat(f.count("select count(*) from dialogue_turn")).isEqualTo(turns);
        jdbc.update("delete from processed_event where consumer=?",batch.toString());
        jdbc.update("delete from outbox_event where correlation_id=?",batch.toString());
    }

    @Test void jobMetricsOnlyAdvanceForSuccessfulWork() {
        jobs.refreshGauge();
        assertThat(meters.get("worker_open_holds").gauge().value()).isEqualTo((double)maintenance.openHolds());
        assertThat(meters.get("worker_job_last_success_timestamp_seconds").tag("job","hold-gauge").gauge().value()).isPositive();
        Instant now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jobs.recoverAt(now);
        double success=meters.get("worker_job_last_success_timestamp_seconds").tag("job","stale-assessment").gauge().value();
        assertThat(success).as("lock rows %s, interrupted %s",jdbc.queryForList("select * from shedlock"),Thread.currentThread().isInterrupted()).isPositive();
        // A missing table forces a real DB failure, then the original relation is restored.
        jdbc.execute("alter table transfer rename to transfer_temporarily_unavailable");
        try {
            jobs.recoverAt(now);
            assertThat(meters.get("worker_job_last_success_timestamp_seconds").tag("job","stale-assessment").gauge().value()).isEqualTo(success);
        } finally { jdbc.execute("alter table transfer_temporarily_unavailable rename to transfer"); }
    }

    @Test void missingMigrationFailsBeforeWorkerConsumersStart() {
        var guard=new com.scamintervention.platform.worker.WorkerSchemaGuard(jdbc);
        assertThatCode(guard::afterSingletonsInstantiated).doesNotThrowAnyException();
        transaction.executeWithoutResult(tx -> {
            jdbc.execute("create schema p15_unmigrated");
            jdbc.execute("set local search_path=p15_unmigrated");
            assertThatThrownBy(guard::afterSingletonsInstantiated).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Worker schema is not ready");
            tx.setRollbackOnly();
        });
    }

    @Test void lifecyclePauseAndResumeKeepsJobsAndConsumersUsable() {
        context.stop();
        try {
            assertThat(context.getBean(com.scamintervention.platform.worker.WorkerShutdown.class).stopping()).isTrue();
        } finally { context.start(); }
        assertThat(context.getBean(com.scamintervention.platform.worker.WorkerShutdown.class).stopping()).isFalse();
        assertThat(context.getBean(org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler.class)
                .getScheduledThreadPoolExecutor().isShutdown()).isFalse();
        UUID id=f.transfer("ASSESSING",Instant.now().minusSeconds(60),null,0);
        jobs.recoverAt(Instant.now());
        assertThat(jdbc.queryForObject("select status from transfer where id=?",String.class,id)).isEqualTo("HELD");
    }
}
