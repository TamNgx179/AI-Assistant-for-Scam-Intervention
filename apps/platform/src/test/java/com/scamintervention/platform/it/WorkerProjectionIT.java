package com.scamintervention.platform.it;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import com.scamintervention.platform.common.messaging.RabbitTopology;
import com.scamintervention.platform.features.review.ReviewProjection;
import com.scamintervention.platform.worker.projector.ReadModelListener;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static com.scamintervention.platform.it.WorkerFixtures.*;

@WorkerIntegrationTest
class WorkerProjectionIT {
    @Autowired JdbcTemplate jdbc;
    @Autowired RabbitTemplate rabbit;
    @Autowired ReviewProjection projection;
    @Autowired JsonMapper json;
    @Autowired RabbitListenerEndpointRegistry registry;
    @Autowired TransactionTemplate transaction;
    @Autowired org.springframework.context.ApplicationContext context;
    @LocalServerPort int port;
    WorkerFixtures f;
    @BeforeEach void setup() { f=new WorkerFixtures(jdbc); }

    @Test void twoConsumersProjectDuplicateAndReorderedEventsWithoutRegressing() {
        UUID id=f.transfer("HELD",Instant.now(),Instant.now().plusSeconds(600),2);
        UUID first=UUID.randomUUID();
        send(first,id,2,"transfer.held",f.event(first,id,2,"transfer.held",Instant.now()));
        await(() -> claimed(first)==1);
        jdbc.update("update transfer set status='RELEASED',released_at=now(),version=3 where id=?",id);
        UUID newer=UUID.randomUUID(),older=UUID.randomUUID();
        send(newer,id,3,"transfer.released",f.event(newer,id,3,"transfer.released",Instant.now()));
        for(int n=0;n<20;n++) send(first,id,2,"transfer.held",f.event(first,id,2,"transfer.held",Instant.now()));
        send(older,id,2,"transfer.held",f.event(older,id,2,"transfer.held",Instant.now().minusSeconds(60)));
        await(() -> claimed(newer)==1 && claimed(older)==1);
        assertThat(f.count("select transfer_version from review_transfer_view where transfer_id=?",id)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select status from review_transfer_view where transfer_id=?",String.class,id)).isEqualTo("RELEASED");
        assertThat(claimed(first)).isEqualTo(1);
        var containers=registry.getListenerContainers().stream()
                .filter(c -> java.util.Arrays.asList(((SimpleMessageListenerContainer)c).getQueueNames()).contains(RabbitTopology.READ_MODEL_QUEUE))
                .map(c -> (SimpleMessageListenerContainer)c).toList();
        assertThat(containers).hasSize(1);
        assertThat(containers.getFirst().getActiveConsumerCount()).isEqualTo(2);
        assertThat(org.springframework.test.util.ReflectionTestUtils.getField(containers.getFirst(),"prefetchCount")).isEqualTo(5);
        assertThat(containers.getFirst().getAcknowledgeMode()).isEqualTo(AcknowledgeMode.MANUAL);
        assertThat(registry.getListenerContainers().stream().map(c -> (SimpleMessageListenerContainer)c)
                .filter(c -> java.util.Arrays.asList(c.getQueueNames()).contains(RabbitTopology.NOTIFICATIONS_QUEUE))
                .findFirst().orElseThrow().getAcknowledgeMode()).isEqualTo(AcknowledgeMode.AUTO);
    }

    @Test void closureAtEqualVersionAndLegacyMessagesMergeIndependently() {
        UUID id=f.transfer("HELD",Instant.now(),Instant.now().plusSeconds(600),2);
        projection.apply(UUID.randomUUID(),id,2L,Instant.now());
        Instant closed=Instant.now();
        jdbc.update("update intervention set status='CLOSED',recommendation='RELEASE_OK',close_reason='AI',closed_at=? where transfer_id=?",ts(closed),id);
        UUID legacy=UUID.randomUUID();
        send(legacy,id,2,"intervention.closed",Map.of("transferId",id,"mode","AI","recommendation","RELEASE_OK","closeReason","AI"));
        await(() -> claimed(legacy)==1);
        assertThat(jdbc.queryForObject("select intervention_status from review_transfer_view where transfer_id=?",String.class,id)).isEqualTo("CLOSED");
        assertThat(f.count("select transfer_version from review_transfer_view where transfer_id=?",id)).isEqualTo(2);
        UUID modern=UUID.randomUUID();
        send(modern,id,2,"intervention.closed",f.event(modern,id,2,"intervention.closed",closed));
        await(() -> claimed(modern)==1);
        projection.apply(UUID.randomUUID(),id,1L,closed.minusSeconds(10));
        assertThat(jdbc.queryForObject("select recommendation from review_transfer_view where transfer_id=?",String.class,id)).isEqualTo("RELEASE_OK");
        assertThat(jdbc.queryForObject("select last_event_at >= ? from review_transfer_view where transfer_id=?",Boolean.class,ts(closed),id)).isTrue();
    }

    @Test void invalidMessagesGoStraightToDlqWithoutAClaim() {
        UUID id=f.transfer("HELD",Instant.now(),Instant.now().plusSeconds(600),2);
        for(int variant=0;variant<7;variant++) {
            UUID event=UUID.randomUUID();
            Map<String,Object> body=new HashMap<>(f.event(event,id,2,"transfer.held",Instant.now()));
            Object content=body;
            Map<String,Object> headers=new HashMap<>(Map.of("type","transfer.held","schemaVersion",1));
            if(variant==0) content="broken-json";
            if(variant==1) headers.put("schemaVersion",2);
            if(variant==2) body.put("eventId",UUID.randomUUID());
            if(variant==3) body.remove("transferVersion");
            if(variant==4) headers.put("type","transfer.unknown");
            if(variant==5) { headers.put("type","intervention.closed"); content=Map.of("transferId",id,"mode","AI","closeReason","AI"); headers.remove("schemaVersion"); }
            if(variant==6) headers.put("schemaVersion",1.5);
            String routing=variant==5?"intervention.closed":"transfer.held";
            MessageProperties props=new MessageProperties(); props.setMessageId(event.toString()); props.getHeaders().putAll(headers);
            byte[] bytes=(content instanceof String s?s:json.writeValueAsString(content)).getBytes(StandardCharsets.UTF_8);
            rabbit.send(RabbitTopology.EVENTS_EXCHANGE,routing,new Message(bytes,props));
            await(() -> deadLetter(event));
            assertThat(claimed(event)).isZero();
        }
        assertThat(f.count("select count(*) from review_transfer_view where transfer_id=?",id)).isZero();
    }

    @Test void futureSourceVersionRetriesFourAttemptsRollsBackThenDeadLetters() {
        UUID id=f.transfer("HELD",Instant.now(),Instant.now().plusSeconds(600),1);
        UUID event=UUID.randomUUID();
        // Sequence increments survive rollback. Only this event is counted by the trigger.
        String seq="attempt_"+event.toString().replace("-","");
        jdbc.execute("create sequence "+seq);
        jdbc.execute("create function "+seq+"() returns trigger language plpgsql as $$ begin if NEW.event_id='"+event+"'::uuid then perform nextval('"+seq+"'); end if; return NEW; end $$");
        jdbc.execute("create trigger "+seq+" before insert on processed_event for each row execute function "+seq+"()");
        try {
            send(event,id,9,"transfer.held",f.event(event,id,9,"transfer.held",Instant.now()));
            await(() -> deadLetter(event));
            assertThat(f.count("select last_value from "+seq)).isEqualTo(4);
            assertThat(claimed(event)).isZero();
            assertThat(f.count("select count(*) from review_transfer_view where transfer_id=?",id)).isZero();
        } finally {
            jdbc.execute("drop trigger "+seq+" on processed_event");
            jdbc.execute("drop function "+seq+"()");
            jdbc.execute("drop sequence "+seq);
        }
    }

    @Test void commitFailureLeavesNoClaimAndNoEarlyAcknowledgement() throws Exception {
        UUID id=f.transfer("HELD",Instant.now(),Instant.now().plusSeconds(600),2),event=UUID.randomUUID();
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var locked=new java.util.concurrent.CountDownLatch(1);
            var release=new java.util.concurrent.CountDownLatch(1);
            Future<?> lock=pool.submit(() -> transaction.executeWithoutResult(tx -> {
                jdbc.queryForObject("select version from transfer where id=? for update",Long.class,id);
                locked.countDown();
                try { release.await(5,java.util.concurrent.TimeUnit.SECONDS); }
                catch(InterruptedException e) { Thread.currentThread().interrupt(); }
            }));
            assertThat(locked.await(3,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            send(event,id,2,"transfer.held",f.event(event,id,2,"transfer.held",Instant.now()));
            Thread.sleep(260); // At least the first real lock timeout, while the source is locked.
            assertThat(claimed(event)).isZero();
            release.countDown(); lock.get();
            await(() -> claimed(event)==1);
        }
        assertThat(f.count("select count(*) from review_transfer_view where transfer_id=?",id)).isEqualTo(1);
    }

    @Test void replayAfterDedupRetentionUsesCurrentSourceAndPreservesDeletedIdentity() {
        UUID id=f.transfer("HELD",Instant.now(),Instant.now().plusSeconds(600),2),event=UUID.randomUUID();
        projection.apply(event,id,2L,Instant.now());
        UUID sender=jdbc.queryForObject("select user_id from transfer where id=?",UUID.class,id);
        jdbc.update("delete from app_user where id=?",sender);
        jdbc.update("delete from processed_event where event_id=?",event);
        projection.apply(event,id,1L,Instant.now().minusSeconds(600));
        assertThat(jdbc.queryForMap("select sender_id,transfer_version from review_transfer_view where transfer_id=?",id))
                .containsEntry("sender_id",null).containsEntry("transfer_version",2L);
    }

    @Test void manualReplayFromDlqWorksOnceSourceIsAvailable() {
        UUID id=f.transfer("HELD",Instant.now(),Instant.now().plusSeconds(600),1),event=UUID.randomUUID();
        send(event,id,2,"transfer.held",f.event(event,id,2,"transfer.held",Instant.now()));
        Message dead=rabbit.receive(RabbitTopology.READ_MODEL_DLQ,3000);
        assertThat(dead).isNotNull();
        // Isolate the message we own from previous tests.
        while(!event.toString().equals(dead.getMessageProperties().getMessageId())) {
            dead=rabbit.receive(RabbitTopology.READ_MODEL_DLQ,3000); assertThat(dead).isNotNull();
        }
        jdbc.update("update transfer set version=2 where id=?",id);
        rabbit.send(RabbitTopology.EVENTS_EXCHANGE,"transfer.held",dead);
        await(() -> claimed(event)==1);
        projection.apply(event,id,2L,Instant.now());
        assertThat(claimed(event)).isEqualTo(1);
    }

    @Test void workerExposesNoBusinessRouteOrAiRuntime() {
        assertThat(Http.send(Http.postJson(port,"/v1/transfers","{}")).statusCode()).isEqualTo(401);
        assertThat(context.getBeansOfType(com.scamintervention.platform.features.ai.AiRiskPort.class)).isEmpty();
        assertThat(context.getBeansWithAnnotation(org.springframework.web.bind.annotation.RestController.class)
                .values().stream().filter(bean -> bean.getClass().getName().startsWith("com.scamintervention.platform.features."))).isEmpty();
        assertThat(Http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:"+port+"/actuator/health/liveness")).GET()).statusCode()).isIn(200,404);
    }

    private long claimed(UUID event) { return f.count("select count(*) from processed_event where event_id=? and consumer='worker.read-model'",event); }
    private boolean deadLetter(UUID event) {
        Message found=rabbit.receive(RabbitTopology.READ_MODEL_DLQ,20);
        return found!=null && event.toString().equals(found.getMessageProperties().getMessageId());
    }
    private void send(UUID event,UUID id,long version,String type,Object body) {
        MessageProperties props=new MessageProperties();
        props.setMessageId(event.toString()); props.setHeader("type",type); props.setHeader("schemaVersion",1);
        rabbit.send(RabbitTopology.EVENTS_EXCHANGE,type,new Message(json.writeValueAsBytes(body),props));
    }
}
