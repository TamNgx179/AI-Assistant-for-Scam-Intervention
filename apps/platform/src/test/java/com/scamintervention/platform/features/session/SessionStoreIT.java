package com.scamintervention.platform.features.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.scamintervention.platform.it.ApiIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The Lua scripts of {@link SessionStore} against a real Redis: the races they exist to close. */
@ApiIntegrationTest
class SessionStoreIT {

    @Autowired
    SessionStore store;

    private UUID open(UUID owner) {
        UUID id = UUID.randomUUID();
        store.open(id, owner, Instant.now());
        return id;
    }

    private String event() {
        return store.eventJson("screen_view", 1, java.util.Map.of());
    }

    @Test
    void parallelBatchesWithTheSameSeqStoreExactlyOneAndKeepTheLastSeq() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = open(owner);
        ExecutorService pool = Executors.newFixedThreadPool(20);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<SessionStore.IngestStatus>> results = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return store.ingest(id, owner, 1, List.of(event()), false).status();
            }));
        }
        start.countDown();
        int accepted = 0;
        for (Future<SessionStore.IngestStatus> result : results) {
            if (result.get() == SessionStore.IngestStatus.ACCEPTED) {
                accepted++;
            }
        }
        pool.shutdown();
        assertThat(accepted).isEqualTo(1);
        assertThat(store.readForScoring(id).orElseThrow().events()).hasSize(1);
        assertThat(store.readForScoring(id).orElseThrow().lastSeq()).isEqualTo(1);
    }

    @Test
    void onlyTheOwnerCanIngestAndAnUnknownSessionIsNotFound() {
        UUID owner = UUID.randomUUID();
        UUID id = open(owner);
        assertThat(store.ingest(id, UUID.randomUUID(), 1, List.of(event()), false).status()).isEqualTo(SessionStore.IngestStatus.NOT_FOUND);
        assertThat(store.ingest(UUID.randomUUID(), owner, 1, List.of(event()), false).status())
                .isEqualTo(SessionStore.IngestStatus.NOT_FOUND);
    }

    @Test
    void aScoreOfAnOlderBatchNeverOverwritesANewerOne() {
        UUID id = open(UUID.randomUUID());
        assertThat(store.writeSnapshot(id, new SessionStore.Snapshot("LOW", List.of(), false, null, 1000, 5))).isTrue();
        assertThat(store.writeSnapshot(id, new SessionStore.Snapshot("HIGH", List.of(), true, "q", 2000, 3))).isFalse();
        assertThat(store.writeSnapshot(id, new SessionStore.Snapshot("HIGH", List.of(), true, "q", 2000, 5))).as("same seq").isFalse();
        assertThat(store.lookup(id).orElseThrow().snapshot().level()).isEqualTo("LOW");
        assertThat(store.writeSnapshot(id, new SessionStore.Snapshot("MEDIUM", List.of(), false, null, 3000, 6))).isTrue();
        assertThat(store.lookup(id).orElseThrow().snapshot().seq()).isEqualTo(6);
    }

    @Test
    void aScoreForAnExpiredSessionIsNotWritten() {
        assertThat(store.writeSnapshot(UUID.randomUUID(), new SessionStore.Snapshot("LOW", List.of(), false, null, 1000, 1))).isFalse();
    }

    @Test
    void theStrongSeqFollowsTheLastBatchWithAStrongEvent() {
        UUID owner = UUID.randomUUID();
        UUID id = open(owner);
        store.ingest(id, owner, 1, List.of(event()), false);
        store.ingest(id, owner, 2, List.of(event()), true);
        store.ingest(id, owner, 3, List.of(event()), false);
        assertThat(store.lookup(id).orElseThrow().strongSeq()).isEqualTo(2);
    }

    @Test
    void claimsAreDebouncedCappedAndGivenBack() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = open(owner);
        assertThat(store.claimScore(id)).isEqualTo(SessionStore.Claim.CLAIMED);
        assertThat(store.claimScore(id)).isEqualTo(SessionStore.Claim.DEBOUNCED);
        store.releaseScore(id);
        assertThat(store.claimScore(id)).as("a released slot can be claimed at once").isEqualTo(SessionStore.Claim.CLAIMED);
        assertThat(store.claimScore(UUID.randomUUID())).isEqualTo(SessionStore.Claim.NO_SESSION);
    }

    @Test
    void theKeptEventsAreBoundedByKeptEvents() {
        UUID owner = UUID.randomUUID();
        UUID id = open(owner);
        for (int seq = 1; seq <= 70; seq++) {
            store.ingest(id, owner, seq, List.of(event(), event(), event()), false);
        }
        // 210 events were sent; app.session.kept-events is 200 by default
        assertThat(store.readForScoring(id).orElseThrow().events()).hasSize(200);
    }
}
