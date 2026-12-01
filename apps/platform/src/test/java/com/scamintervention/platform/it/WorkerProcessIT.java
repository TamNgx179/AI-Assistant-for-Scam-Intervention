package com.scamintervention.platform.it;

import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;
import com.scamintervention.platform.common.messaging.RabbitTopology;
import com.scamintervention.platform.features.review.ReviewProjection;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.DockerClientFactory;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static com.scamintervention.platform.it.WorkerFixtures.*;

/** Actual Linux JVMs: docker stop sends SIGTERM, docker kill sends SIGKILL. */
@WorkerIntegrationTest
class WorkerProcessIT {
    /** The host as seen from a container (Testcontainers host port exposure). */
    static final String HOST="host.testcontainers.internal";
    @Autowired PostgreSQLContainer postgres;
    @Autowired RabbitMQContainer broker;
    @Autowired JdbcTemplate jdbc;
    @Autowired RabbitTemplate rabbit;
    @Autowired ReviewProjection projection;
    @Autowired RabbitListenerEndpointRegistry registry;
    @Autowired TransactionTemplate transaction;
    @Autowired JsonMapper json;
    WorkerFixtures f;
    GenericContainer<?> redis;
    final List<GenericContainer<?>> children=new ArrayList<>();

    @BeforeEach void setup() {
        f=new WorkerFixtures(jdbc);
        registry.stop();
        while(rabbit.receive(RabbitTopology.READ_MODEL_QUEUE,10)!=null) { }
        redis=new GenericContainer<>("redis:7.4.2-alpine").withExposedPorts(6379)
                .withCommand("redis-server","--requirepass","worker-process-test-only");
        redis.start();
    }
    @AfterEach void cleanup() {
        for(var child:children) {
            if (child.getContainerId()!=null) {
                try { Files.writeString(Path.of("build/p15-process-"+child.getContainerId().substring(0,8)+".log"),child.getLogs()); }
                catch (Exception ignored) { }
            }
            child.stop();
        }
        if(redis!=null) redis.stop();
        registry.start();
    }

    GenericContainer<?> child(boolean jobs,int consumers) {
        Path jar=Path.of("build/libs/platform.jar").toAbsolutePath();
        assertThat(jar).exists();
        // The child reaches the test's dependencies through their mapped host ports. host.docker.internal
        // only exists on Docker Desktop; Testcontainers' host port exposure works on Linux CI as well.
        int pg=postgres.getMappedPort(5432), rd=redis.getMappedPort(6379), mq=broker.getMappedPort(5672);
        org.testcontainers.Testcontainers.exposeHostPorts(pg, rd, mq);
        var container=new GenericContainer<>("eclipse-temurin:21-jre")
                .withAccessToHost(true)
                .withFileSystemBind(jar.toString(),"/app/platform.jar",BindMode.READ_ONLY)
                .withExposedPorts(8091)
                .withEnv("PLATFORM_ENV_FILE","/absent/process-test.properties")
                .withEnv("POSTGRES_HOST",HOST)
                .withEnv("POSTGRES_HOST_PORT",Integer.toString(pg))
                .withEnv("POSTGRES_DB",postgres.getDatabaseName())
                .withEnv("POSTGRES_USER",postgres.getUsername())
                .withEnv("POSTGRES_PASSWORD",postgres.getPassword())
                .withEnv("REDIS_HOST",HOST)
                .withEnv("REDIS_HOST_PORT",Integer.toString(rd))
                .withEnv("REDIS_PASSWORD","worker-process-test-only")
                .withEnv("RABBITMQ_HOST",HOST)
                .withEnv("RABBITMQ_AMQP_HOST_PORT",Integer.toString(mq))
                .withEnv("RABBITMQ_USER",broker.getAdminUsername())
                .withEnv("RABBITMQ_PASSWORD",broker.getAdminPassword())
                .withEnv("JWT_SECRET",TestProperties.JWT_SECRET_VALUE)
                .withEnv("WORKER_CONSUMERS",Integer.toString(consumers))
                .withCommand("java","-Xmx192m","-jar","/app/platform.jar","--spring.profiles.active=worker",
                        "--app.worker.jobs-enabled="+jobs,"--app.worker.expiry-interval=500ms",
                        "--app.worker.stale-interval=500ms","--app.worker.gauge-interval=500ms")
                .waitingFor(Wait.forHttp("/actuator/health").forStatusCode(200).withStartupTimeout(Duration.ofSeconds(90)));
        children.add(container);
        container.start();
        return container;
    }

    @Test void twoLinuxWorkersRespectSharedLeaseAndExpire120HoldsWithoutMoneyChanges() throws Exception {
        Instant now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        List<UUID> ids=new ArrayList<>();
        for(int n=0;n<120;n++) ids.add(f.transfer("HELD",now.minusSeconds(1000),now.minusSeconds(1),2));
        long money=f.count("select sum(balance_minor) from app_user");
        jdbc.update("""
                insert into shedlock(name,lock_until,locked_at,locked_by)
                values ('hold-expiry',timezone('UTC',now())+interval '5 minutes',timezone('UTC',now()),'external-test-holder')
                on conflict(name) do update set lock_until=timezone('UTC',now())+interval '5 minutes',locked_by='external-test-holder'
                """);
        var one=child(true,1);
        var two=child(true,2);
        assertThat(one.isRunning()).isTrue();assertThat(two.isRunning()).isTrue();
        Thread.sleep(700);
        assertThat(f.count("select count(*) from transfer where id=any(?) and status='EXPIRED'",(Object)ids.toArray(UUID[]::new))).isZero();
        jdbc.execute("create function p15_slow_expiry() returns trigger language plpgsql as $$ begin if NEW.status='EXPIRED' and OLD.status='HELD' then perform pg_sleep(0.03); end if; return NEW; end $$");
        jdbc.execute("create trigger p15_slow_expiry before update on transfer for each row execute function p15_slow_expiry()");
        // Simulate lease expiration after its owner has died. Both processes observe the same DB lease.
        GenericContainer<?> stopped;
        try {
            jdbc.update("update shedlock set lock_until=timezone('UTC',now())-interval '1 second' where name='hold-expiry'");
            await(() -> expired(ids)>0);
            assertThat(expired(ids)).isLessThan(120);
            String owner=jdbc.queryForObject("select locked_by from shedlock where name='hold-expiry'",String.class);
            assertThat(java.util.List.of(one.getContainerId().substring(0,12),two.getContainerId().substring(0,12))).contains(owner);
            stopped=one.getContainerId().startsWith(owner) ? one : two;
            // Stop the actual lock holder inside its bounded batch. The other process finishes the work.
            gracefulStop(stopped);
            await(() -> expired(ids)==120);
        } finally {
            jdbc.execute("drop trigger p15_slow_expiry on transfer");
            jdbc.execute("drop function p15_slow_expiry()");
        }
        for(UUID id:ids) {
            assertThat(f.count("select count(*) from outbox_event where type='transfer.cancelled' and payload->>'transferId'=? and payload->'payload'->>'reason'='EXPIRED'",id.toString())).isEqualTo(1);
            assertThat(f.count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
        }
        assertThat(f.count("select sum(balance_minor) from app_user")).isEqualTo(money);
        assertThat(f.count("select count(*) from outbox_event where type='transfer.cancelled' and status='PENDING' and payload->'payload'->>'reason'='EXPIRED'")).isGreaterThanOrEqualTo(120);
        gracefulStop(stopped==one ? two : one);
    }

    @Test void killDuring100EventsThenRestartAlsoRecoversCommitBeforeAck() throws Exception {
        List<UUID> ids=new ArrayList<>(),events=new ArrayList<>();
        Instant now=Instant.now();
        for(int n=0;n<100;n++) {
            UUID id=f.transfer("HELD",now,now.plusSeconds(900),2),event=UUID.randomUUID();
            ids.add(id);events.add(event);
            publish(event,id,now);
        }
        // Real broker basic.get delivery. Commit its projection, then close the channel without ack.
        rabbit.execute(channel -> {
            var message=channel.basicGet(RabbitTopology.READ_MODEL_QUEUE,false);
            assertThat(message).isNotNull();
            var node=json.readTree(message.getBody());
            projection.apply(UUID.fromString(node.path("eventId").stringValue()),
                    UUID.fromString(node.path("transferId").stringValue()),2L,now);
            channel.abort();
            return null;
        });
        assertThat(projected(ids)).isEqualTo(1);
        jdbc.execute("create function p15_slow_projection() returns trigger language plpgsql as $$ begin perform pg_sleep(0.1); return NEW; end $$");
        jdbc.execute("create trigger p15_slow_projection before insert on processed_event for each row execute function p15_slow_projection()");
        try {
            var first=child(false,2);
            await(() -> projected(ids)>1);
            assertThat(projected(ids)).isLessThan(100);
            DockerClientFactory.instance().client().killContainerCmd(first.getContainerId()).withSignal("KILL").exec();
            var restarted=child(false,2);
            await(() -> projected(ids)==100);
            for(UUID event:events) assertThat(f.count("select count(*) from processed_event where event_id=?",event)).isEqualTo(1);
            assertThat(f.count("select count(*) from ledger_entry where transfer_id=any(?)",(Object)ids.toArray(UUID[]::new))).isZero();
            gracefulStop(restarted);
        } finally {
            jdbc.execute("drop trigger p15_slow_projection on processed_event");
            jdbc.execute("drop function p15_slow_projection()");
        }
    }

    @Test void sigtermDuringDatabaseLockAndRetryRequeuesWorkWithin20Seconds() throws Exception {
        UUID id=f.transfer("HELD",Instant.now(),Instant.now().plusSeconds(900),2),event=UUID.randomUUID();
        var process=child(false,1);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var locked=new java.util.concurrent.CountDownLatch(1);
            var release=new java.util.concurrent.CountDownLatch(1);
            var holder=pool.submit(() -> transaction.executeWithoutResult(tx -> {
                jdbc.queryForObject("select version from transfer where id=? for update",Long.class,id);locked.countDown();
                try { release.await(30,TimeUnit.SECONDS); } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
            }));
            assertThat(locked.await(3,TimeUnit.SECONDS)).isTrue();
            publish(event,id,Instant.now());
            Thread.sleep(300);
            try { gracefulStop(process); }
            finally { release.countDown(); }
            holder.get();
        }
        var restarted=child(false,1);
        await(() -> f.count("select count(*) from processed_event where event_id=?",event)==1);
        gracefulStop(restarted);
    }

    void gracefulStop(GenericContainer<?> process) throws Exception {
        long start=System.nanoTime();
        DockerClientFactory.instance().client().stopContainerCmd(process.getContainerId()).withTimeout(20).exec();
        double seconds=(System.nanoTime()-start)/1_000_000_000.0;
        var state=DockerClientFactory.instance().client().inspectContainerCmd(process.getContainerId()).exec().getState();
        assertThat(seconds).as("SIGTERM shutdown seconds").isLessThan(20);
        assertThat(state.getExitCodeLong()).as("No forced SIGKILL").isNotEqualTo(137L);
        assertThat(process.getLogs()).contains("Shutdown completed");
        Path log=Path.of("build/p15-process-"+process.getContainerId().substring(0,8)+".log");
        Files.writeString(log,process.getLogs());
        System.out.println("P15 SIGTERM exit="+state.getExitCodeLong()+" wallSeconds="+seconds);
    }
    long expired(List<UUID> ids) { return f.count("select count(*) from transfer where id=any(?) and status='EXPIRED'",(Object)ids.toArray(UUID[]::new)); }
    long projected(List<UUID> ids) { return f.count("select count(*) from review_transfer_view where transfer_id=any(?)",(Object)ids.toArray(UUID[]::new)); }
    void publish(UUID event,UUID id,Instant now) {
        var properties=new MessageProperties();properties.setMessageId(event.toString());properties.setHeader("type","transfer.held");properties.setHeader("schemaVersion",1);
        rabbit.send(RabbitTopology.EVENTS_EXCHANGE,"transfer.held",new Message(json.writeValueAsBytes(f.event(event,id,2,"transfer.held",now)),properties));
    }
}
