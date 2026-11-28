package com.scamintervention.platform.worker.jobs;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.List;
import com.scamintervention.platform.common.outbox.OutboxRetention;
import com.scamintervention.platform.config.WorkerProperties;
import com.scamintervention.platform.features.review.ReviewRetention;
import com.scamintervention.platform.features.transfer.TransferMaintenance;
import com.scamintervention.platform.worker.WorkerShutdown;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("worker")
public class WorkerJobs {
    private static final Logger log=LoggerFactory.getLogger(WorkerJobs.class);
    private final TransferMaintenance transfers;
    private final OutboxRetention outbox;
    private final ReviewRetention review;
    private final LockingTaskExecutor locks;
    private final WorkerShutdown shutdown;
    private final WorkerProperties properties;
    private final ConcurrentHashMap<String,AtomicLong> lastSuccess=new ConcurrentHashMap<>();
    private final AtomicLong holds=new AtomicLong();
    public WorkerJobs(TransferMaintenance transfers,OutboxRetention outbox,ReviewRetention review,
            LockingTaskExecutor locks,WorkerShutdown shutdown,WorkerProperties properties,MeterRegistry meters) {
        this.transfers=transfers;
        this.outbox=outbox;
        this.review=review;
        this.locks=locks;
        this.shutdown=shutdown;
        this.properties=properties;
        for (String name : List.of("hold-expiry","stale-assessment","retention-cleanup","hold-gauge")) {
            var value=new AtomicLong();
            lastSuccess.put(name,value);
            Gauge.builder("worker_job_last_success_timestamp_seconds",value,AtomicLong::doubleValue)
                    .tag("job",name).register(meters);
        }
        Gauge.builder("worker_open_holds",holds,AtomicLong::doubleValue).register(meters);
    }

    @Scheduled(fixedDelayString="${app.worker.expiry-interval:30s}",initialDelayString="${app.worker.expiry-interval:30s}")
    public void expireScheduled() { if (properties.jobsEnabled()) expireAt(Instant.now()); }
    @Scheduled(fixedDelayString="${app.worker.stale-interval:15s}",initialDelayString="${app.worker.stale-interval:15s}")
    public void staleScheduled() { if (properties.jobsEnabled()) recoverAt(Instant.now()); }
    @Scheduled(fixedDelayString="${app.worker.cleanup-interval:1h}",initialDelayString="${app.worker.cleanup-interval:1h}")
    public void cleanupScheduled() { if (properties.jobsEnabled()) cleanupAt(Instant.now()); }
    @Scheduled(fixedDelayString="${app.worker.gauge-interval:15s}",initialDelayString="${app.worker.gauge-interval:15s}")
    public void gaugeScheduled() {
        if (properties.jobsEnabled()) refreshGauge();
    }
    public void refreshGauge() {
        if (shutdown.stopping()) return;
        try { holds.set(transfers.openHolds()); success("hold-gauge"); }
        catch (RuntimeException e) { failure("hold-gauge",e); }
    }

    public void expireAt(Instant now) {
        locked("hold-expiry",() -> {
            long budget=System.nanoTime()+Duration.ofSeconds(8).toNanos();
            boolean ok=batch(() -> transfers.expiryCandidates(now),transfers::expire,now,budget);
            ok &= batch(() -> transfers.reminderCandidates(now),transfers::remind,now,budget);
            return ok;
        });
    }
    public void recoverAt(Instant now) {
        locked("stale-assessment",() -> batch(() -> transfers.staleCandidates(now),transfers::recover,now,
                System.nanoTime()+Duration.ofSeconds(8).toNanos()));
    }
    public void cleanupAt(Instant now) {
        locked("retention-cleanup",() -> {
            outbox.cleanup(now.minus(Duration.ofDays(7)));
            if (shutdown.stopping() || Thread.currentThread().isInterrupted()) return false;
            review.cleanup(now.minus(Duration.ofDays(7)));
            return true;
        });
    }

    private boolean batch(Supplier<List<UUID>> candidates,BiFunction<UUID,Instant,Boolean> action,Instant now,long until) {
        if (shutdown.stopping() || Thread.currentThread().isInterrupted() || System.nanoTime()>=until) return false;
        boolean ok=true;
        for (UUID id : candidates.get()) {
            if (shutdown.stopping() || Thread.currentThread().isInterrupted() || System.nanoTime()>=until) return false;
            try { action.apply(id,now); }
            catch (RuntimeException e) { ok=false; failure("candidate",e); }
        }
        return ok;
    }

    private void locked(String name,Supplier<Boolean> work) {
        if (shutdown.stopping() || Thread.currentThread().isInterrupted()) return;
        try {
            // Work is bounded to < 12 seconds, with a 60-second crash-recovery lease.
            locks.executeWithLock((Runnable) () -> {
                if (shutdown.stopping()) return;
                if (work.get()) success(name);
            },new LockConfiguration(Instant.now(),name,Duration.ofSeconds(60),Duration.ZERO));
        } catch (RuntimeException e) { failure(name,e); }
    }
    private void success(String name) { lastSuccess.get(name).set(Instant.now().getEpochSecond()); }
    private void failure(String name,RuntimeException e) {
        log.warn("worker_job_failed job={} error={}",name,e.getClass().getSimpleName());
    }
}
