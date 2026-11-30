package com.scamintervention.platform.it;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.features.ai.ScriptedAiConfig;
import com.scamintervention.platform.features.transfer.TransferMaintenance;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import static org.assertj.core.api.Assertions.*;
import static com.scamintervention.platform.it.WorkerFixtures.*;

@ApiIntegrationTest
@Import(ScriptedAiConfig.class)
@TestPropertySource(properties={"app.transfer.create-per-user=500","app.transfer.answers-per-user=500",
        "app.ai.deadlines.assess=4s","app.ai.circuit-breaker.sliding-window-size=1000"})
class WorkerApiRaceIT {
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransferMaintenance maintenance;
    TransferIT helper;
    @BeforeEach void setup() {
        helper=new TransferIT(); helper.port=port; helper.jdbc=jdbc;
        ScriptedAiConfig.SERVICE.mode=ScriptedAiConfig.Mode.MEDIUM_WITH_QUESTION;
        ScriptedAiConfig.SERVICE.dialogueMode=ScriptedAiConfig.DialogueMode.RELEASE;
        ScriptedAiConfig.SERVICE.dialogueDelayMillis=0;
    }
    @AfterEach void reset() {
        ScriptedAiConfig.SERVICE.mode=ScriptedAiConfig.Mode.LOW;
        ScriptedAiConfig.SERVICE.dialogueMode=ScriptedAiConfig.DialogueMode.AUTO;
        ScriptedAiConfig.SERVICE.dialogueDelayMillis=0;
    }
    record Held(TransferIT.User sender,UUID id,long version) { }
    Held held() {
        var sender=helper.newUser();var recipient=helper.newUser();
        var response=helper.transfer(sender,UUID.randomUUID(),recipient.username(),TransferIT.AMOUNT,TransferIT.CALM,null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return new Held(sender,UUID.fromString(JsonPath.read(response.body(),"$.id")),
                ((Number)JsonPath.read(response.body(),"$.version")).longValue());
    }
    long count(String sql,Object...args) { return jdbc.queryForObject(sql,Long.class,args); }

    @Test void expiryRacingReleaseCannotDebitWhenHoldIsAlreadyExpired() throws Exception {
        Held h=held();
        jdbc.update("update intervention set status='CLOSED',recommendation='RELEASE_OK',close_reason='AI',closed_at=now() where transfer_id=?",h.id());
        jdbc.update("update transfer set expires_at=now()-interval '1 second' where id=?",h.id());
        long balance=count("select balance_minor from app_user where id=?::uuid",h.sender().id());
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var release=pool.submit(() -> Http.send(Http.authedPostJson(port,h.sender().access(),"/v1/transfers/"+h.id()+"/release",
                    "{\"expectedVersion\":"+h.version()+",\"pin\":\"739184\"}")));
            var expire=pool.submit(() -> maintenance.expire(h.id(),Instant.now()));
            assertThat(release.get().statusCode()).isEqualTo(409);
            assertThat(expire.get()).isTrue();
        }
        assertThat(count("select balance_minor from app_user where id=?::uuid",h.sender().id())).isEqualTo(balance);
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",h.id())).isZero();
    }

    @Test void expiryRacingCancelProducesOneTerminalEvent() throws Exception {
        Held h=held();
        jdbc.update("update transfer set expires_at=now()-interval '1 second' where id=?",h.id());
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var cancel=pool.submit(() -> Http.send(Http.authedPostJson(port,h.sender().access(),"/v1/transfers/"+h.id()+"/cancel",
                    "{\"expectedVersion\":"+h.version()+"}")));
            var expire=pool.submit(() -> maintenance.expire(h.id(),Instant.now()));
            assertThat(cancel.get().statusCode()).isIn(200,409);
            expire.get();
        }
        assertThat(jdbc.queryForObject("select status from transfer where id=?",String.class,h.id())).isIn("CANCELLED","EXPIRED");
        assertThat(count("select count(*) from outbox_event where type='transfer.cancelled' and payload->>'transferId'=?",h.id().toString())).isEqualTo(1);
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",h.id())).isZero();
    }

    @Test void lateLowAssessCannotReleaseAfterStaleRecovery() throws Exception {
        var sender=helper.newUser();var recipient=helper.newUser();
        ScriptedAiConfig.SERVICE.mode=ScriptedAiConfig.Mode.SLOW;
        UUID key=UUID.randomUUID();
        int calls=ScriptedAiConfig.SERVICE.assessCalls.get();
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var request=pool.submit(() -> helper.transfer(sender,key,recipient.username(),TransferIT.AMOUNT,TransferIT.CALM,null));
            await(() -> ScriptedAiConfig.SERVICE.assessCalls.get()>calls);
            UUID id=jdbc.queryForObject("select id from transfer where idempotency_key=?",UUID.class,key);
            Instant now=Instant.now();
            jdbc.update("update transfer set created_at=? where id=?",ts(now.minusSeconds(31)),id);
            assertThat(maintenance.recover(id,now)).isTrue();
            var response=request.get();
            assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
            assertThat(JsonPath.<String>read(response.body(),"$.status")).isEqualTo("HELD");
            assertThat(jdbc.queryForObject("select hold_mode from transfer where id=?",String.class,id)).isEqualTo("SCRIPTED");
            assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
            assertThat(count("select count(*) from intervention where transfer_id=?",id)).isEqualTo(1);
        }
    }

    @Test void lateDialogueCloseCannotReopenExpiredHold() throws Exception {
        Held h=held();
        ScriptedAiConfig.SERVICE.dialogueDelayMillis=600;
        int calls=ScriptedAiConfig.SERVICE.converseCalls.get();
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var answer=pool.submit(() -> Http.send(Http.authedPostJson(port,h.sender().access(),"/v1/transfers/"+h.id()+"/answers",
                    "{\"turnSeq\":1,\"answer\":\"I verified independently\"}")));
            await(() -> ScriptedAiConfig.SERVICE.converseCalls.get()>calls);
            jdbc.update("update transfer set expires_at=now()-interval '1 second' where id=?",h.id());
            assertThat(maintenance.expire(h.id(),Instant.now())).isTrue();
            var response=answer.get();
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            assertThat(JsonPath.<String>read(response.body(),"$.status")).isEqualTo("EXPIRED");
            assertThat(jdbc.queryForObject("select close_reason from intervention where transfer_id=?",String.class,h.id())).isEqualTo("TRANSFER_FINAL");
            assertThat(count("select count(*) from ledger_entry where transfer_id=?",h.id())).isZero();
        }
    }
}
