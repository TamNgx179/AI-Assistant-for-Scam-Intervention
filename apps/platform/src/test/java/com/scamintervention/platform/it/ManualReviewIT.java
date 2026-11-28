package com.scamintervention.platform.it;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.*;
import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.common.security.JwtService;
import com.scamintervention.platform.common.security.Role;
import com.scamintervention.platform.features.transfer.TransferMaintenance;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.assertj.core.api.Assertions.*;
import static com.scamintervention.platform.it.WorkerFixtures.*;

@ApiIntegrationTest
class ManualReviewIT {
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired PasswordEncoder encoder;
    @Autowired TransferMaintenance maintenance;
    WorkerFixtures f; UUID id,sender;String owner,other,admin,reviewer;
    static final String REASON="Tôi đã kiểm tra và biết rõ người nhận tiền.";
    static final String RESPONSE="Đã đối chiếu thông tin và phản hồi cho khách.";
    @BeforeEach void setup() {
        f=new WorkerFixtures(jdbc);
        id=f.transfer("HELD",Instant.now(),Instant.now().plusSeconds(600),2);
        sender=jdbc.queryForObject("select user_id from transfer where id=?",UUID.class,id);
        jdbc.update("update app_user set pin_hash=?,pin_set_at=now() where id=?",encoder.encode("739184"),sender);
        owner=jwt.issue(sender,Role.USER).value();
        other=jwt.issue(f.user(),Role.USER).value();
        admin=jwt.issue(f.user(),Role.ADMIN).value();
        reviewer=jwt.issue(f.user(),Role.REVIEWER).value();
    }

    String path() { return "/v1/review/transfers/"+id+"/decisions"; }
    HttpResponse<String> get(String path,String token) { return Http.send(Http.bearer(Http.get(port,path),token)); }
    HttpResponse<String> post(String path,String token,String body) { return Http.send(Http.authedPostJson(port,token,path,body)); }
    UUID request() { return UUID.randomUUID(); } // Command ID, not a customer request.
    HttpResponse<String> decision(UUID command,String token,String action,long version,String reason) {
        return decisionFor(id,command,null,token,action,version,reason);
    }
    HttpResponse<String> decisionFor(UUID transfer,UUID command,UUID previous,String token,String action,long version,String reason) {
        return post("/v1/review/transfers/"+transfer+"/decisions",token,
                "{\"commandId\":\""+command+"\",\"expectedDecisionId\":"+(previous==null?"null":"\""+previous+"\"")+
                ",\"expectedVersion\":"+version+",\"action\":\""+action+"\",\"reason\":\""+reason+"\"}");
    }
    HttpResponse<String> decide(UUID command,String action) { return decision(command,admin,action,2,RESPONSE); }
    void ok(HttpResponse<String> response) { assertThat(response.statusCode()).as(response.body()).isEqualTo(200); }
    long count(String sql,Object...args) { return f.count(sql,args); }
    long balance() { return count("select balance_minor from app_user where id=?",sender); }
    HttpResponse<String> release(String pin,long version) {
        return post("/v1/transfers/"+id+"/release",owner,"{\"expectedVersion\":"+version+",\"pin\":\""+pin+"\"}");
    }
    void code(HttpResponse<String> response,int status,String code) { AuthFlowIT.assertProblem(response,status,code); }


    @Test void proactiveCommandsEnforceRolesAndRemoveCustomerRequestEndpoints() {
        assertThat(Http.send(Http.postJson(port,path(),"{}")).statusCode()).isEqualTo(401);
        UUID command=request();
        for(String token:List.of(owner,other,reviewer))
            assertThat(decision(command,token,"APPROVE",2,RESPONSE).statusCode()).isEqualTo(403);
        for(String suffix:List.of("/appeal","/appeal/decision")) {
            String old=suffix.equals("/appeal")?"/v1/transfers/"+id+suffix:"/v1/review/transfers/"+id+suffix;
            assertThat(post(old,suffix.equals("/appeal")?owner:admin,"{}").statusCode()).isEqualTo(404);
        }
        assertThat(get("/v1/review/appeals",admin).statusCode()).isEqualTo(404);
        ok(decide(command,"APPROVE"));
        assertThat(count("select count(*) from transfer_appeal where transfer_id=?",id)).isZero();
        assertThat(count("select count(*) from transfer_review_decision where transfer_id=?",id)).isOne();
    }

    @Test void approvalLeavesMoneyAndAiUntouchedUntilOwnerConfirmsPinExactlyOnce() {
        UUID appeal=request();long before=balance();
        code(release("739184",2),409,"RELEASE_NOT_ALLOWED");
        Instant start=Instant.now();var approved=decide(appeal,"APPROVE");ok(approved);
        Instant deadline=Instant.parse(JsonPath.read(approved.body(),"$.approvalExpiresAt"));
        assertThat(deadline).isBetween(start.plusSeconds(295),Instant.now().plusSeconds(301));
        assertThat(balance()).isEqualTo(before);
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
        assertThat(jdbc.queryForObject("select recommendation from intervention where transfer_id=?",String.class,id)).isNull();
        assertThat(JsonPath.<Boolean>read(get("/v1/transfers/"+id,owner).body(),"$.intervention.canRelease")).isTrue();
        assertThat(release("000000",2).statusCode()).isIn(400,401,403,423);
        assertThat(balance()).isEqualTo(before);
        ok(release("739184",2));ok(release("739184",2));
        assertThat(balance()).isEqualTo(before-10000);
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select status from intervention where transfer_id=?",String.class,id)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("select recommendation from intervention where transfer_id=?",String.class,id)).isNull();
    }

    @Test void grantCannotOutliveOriginalHoldOrAuthorizeStaleVersion() {
        UUID appeal=request();
        jdbc.update("update transfer set expires_at=now()+interval '30 seconds' where id=?",id);
        ok(decide(appeal,"APPROVE"));
        assertThat(jdbc.queryForObject("""
                select d.approval_expires_at=t.expires_at from transfer_review_decision d join transfer t on t.id=d.transfer_id
                where t.id=?
                """,Boolean.class,id)).isTrue();
        jdbc.update("update transfer set version=version+1 where id=?",id);
        code(release("739184",3),409,"RELEASE_NOT_ALLOWED");
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
    }

    @Test void expiredApprovalAndExpiredOriginalHoldDoNotMoveMoney() {
        UUID appeal=request();ok(decide(appeal,"APPROVE"));
        jdbc.update("update transfer_review_decision set approval_expires_at=now()-interval '1 second' where transfer_id=?",id);
        code(release("739184",2),409,"RELEASE_NOT_ALLOWED");
        jdbc.update("update transfer set expires_at=now()-interval '1 second' where id=?",id);
        code(release("739184",2),409,"HOLD_EXPIRED");
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
    }

    @Test void adminCannotApproveExpiredOrStaleOrWrongRequest() {
        UUID appeal=request();
        code(decision(appeal,admin,"APPROVE",99,RESPONSE),409,"VERSION_CONFLICT");
        assertThat(decision(appeal,admin,"OTHER",2,RESPONSE).statusCode()).isEqualTo(400);
        assertThat(decision(appeal,admin,"REJECT",2,RESPONSE).statusCode()).isEqualTo(400);
        assertThat(decision(appeal,admin,"APPROVE",2,"short").statusCode()).isEqualTo(400);
        assertThat(decision(appeal,admin,"APPROVE",2,"x".repeat(501)).statusCode()).isEqualTo(400);
        jdbc.update("update transfer set expires_at=now()-interval '1 second' where id=?",id);
        code(decide(appeal,"APPROVE"),409,"HOLD_EXPIRED");
        code(decide(appeal,"CANCEL"),409,"HOLD_EXPIRED");
        assertThat(count("select count(*) from transfer_review_decision where transfer_id=?",id)).isZero();
    }

    @Test void cancellationAuditsAndPublishesAdminReasonWithoutDebiting() {
        UUID appeal=request();long before=balance();
        ok(decide(appeal,"CANCEL"));ok(decide(appeal,"CANCEL"));
        assertThat(balance()).isEqualTo(before);
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
        assertThat(jdbc.queryForObject("select status from transfer where id=?",String.class,id)).isEqualTo("CANCELLED");
        assertThat(count("select count(*) from outbox_event where type='transfer.cancelled' and payload->>'transferId'=? and payload->'payload'->>'reason'='ADMIN_REVIEW'",id.toString())).isOne();
        assertThat(jdbc.queryForObject("select before_status||'/'||after_status from transfer_review_decision where transfer_id=?",String.class,id)).isEqualTo("HELD/CANCELLED");
        code(decide(appeal,"APPROVE"),409,"REVIEW_COMMAND_CONFLICT");
        code(release("739184",3),409,"TRANSFER_STATE_CONFLICT");
    }

    @Test void competingAdminsCannotReplaceAnImmutableDecision() throws Exception {
        UUID appeal=request();
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=pool.submit(()->decide(appeal,"APPROVE"));
            var b=pool.submit(()->decide(appeal,"CANCEL"));
            assertThat(List.of(a.get().statusCode(),b.get().statusCode())).containsExactlyInAnyOrder(200,409);
        }
        assertThat(count("select count(*) from transfer_review_decision where transfer_id=?",id)).isOne();
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
    }

    @Test void expiryAndApprovalRaceNeverMakesExpiredMoneyReleasable() throws Exception {
        UUID appeal=request();
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var approval=pool.submit(()->decide(appeal,"APPROVE"));
            var expiry=pool.submit(()->maintenance.expire(id,Instant.now().plusSeconds(700)));
            assertThat(approval.get().statusCode()).isIn(200,409);
            assertThat(expiry.get()).isTrue();
        }
        code(release("739184",3),409,"TRANSFER_STATE_CONFLICT");
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
    }


    @Test void commandReplayCannotChangeBodyActorOrTransferAndHistoryIsAppendOnly() {
        UUID first=request();ok(decide(first,"APPROVE"));ok(decide(first,"APPROVE"));
        code(decision(first,admin,"CANCEL",2,RESPONSE),409,"REVIEW_COMMAND_CONFLICT");
        code(decision(first,jwt.issue(f.user(),Role.ADMIN).value(),"APPROVE",2,RESPONSE),409,"REVIEW_COMMAND_CONFLICT");
        UUID another=f.transfer("HELD",Instant.now(),Instant.now().plusSeconds(600),2);
        code(decisionFor(another,first,null,admin,"APPROVE",2,RESPONSE),409,"REVIEW_COMMAND_CONFLICT");
        code(decide(request(),"CANCEL"),409,"REVIEW_DECISION_CONFLICT");
        UUID second=request();
        ok(decisionFor(id,second,first,admin,"APPROVE",2,"Đã kiểm tra lại thông tin độc lập."));
        assertThat(count("select count(*) from transfer_review_decision where transfer_id=?",id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select reason from transfer_review_decision where id=?",String.class,first)).isEqualTo(RESPONSE);
        ok(decide(first,"APPROVE")); // Replay remains safe after another decision.
        assertThat(count("select count(*) from transfer_review_decision where transfer_id=?",id)).isEqualTo(2);
    }

    @Test void terminalStatesCannotBeEditedOrResurrected() {
        for(String status:List.of("RELEASED","CANCELLED","EXPIRED")) {
            UUID terminal=f.transfer(status,Instant.now(),Instant.now().plusSeconds(600),2);
            for(String action:List.of("APPROVE","CANCEL"))
                code(decisionFor(terminal,request(),null,admin,action,2,RESPONSE),409,"TRANSFER_STATE_CONFLICT");
        }
    }

    @Test void approvedReleaseStillChecksOwnerVersionFundsAndRecipient() {
        ok(decide(request(),"APPROVE"));
        assertThat(post("/v1/transfers/"+id+"/release",other,"{\"expectedVersion\":2,\"pin\":\"739184\"}").statusCode()).isEqualTo(404);
        code(release("739184",99),409,"VERSION_CONFLICT");
        jdbc.update("update app_user set balance_minor=0 where id=?",sender);
        code(release("739184",2),422,"INSUFFICIENT_BALANCE");
        jdbc.update("update app_user set balance_minor=1000000 where id=?",sender);
        jdbc.update("update transfer set recipient_id=null where id=?",id);
        code(release("739184",2),409,"RECIPIENT_UNAVAILABLE");
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
    }

    @Test void approvalCanBeReviewedAgainAfterItsWindowExpiresWithoutExtendingHold() {
        UUID first=request();ok(decide(first,"APPROVE"));
        jdbc.update("update transfer_review_decision set approval_expires_at=now()-interval '1 second' where id=?",first);
        code(release("739184",2),409,"RELEASE_NOT_ALLOWED");
        UUID second=request();ok(decisionFor(id,second,first,admin,"APPROVE",2,RESPONSE));
        ok(release("739184",2));
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isEqualTo(2);
    }

    @Test void releaseVersusAdminCancelSerializesToOneMoneyOutcome() throws Exception {
        UUID first=request();ok(decide(first,"APPROVE"));
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=pool.submit(()->release("739184",2));
            var b=pool.submit(()->decisionFor(id,request(),first,admin,"CANCEL",2,RESPONSE));
            assertThat(List.of(a.get().statusCode(),b.get().statusCode())).containsExactlyInAnyOrder(200,409);
        }
        String status=jdbc.queryForObject("select status from transfer where id=?",String.class,id);
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isEqualTo(status.equals("RELEASED")?2:0);
    }

    @Test void senderCancelVersusAdminApprovalCannotRestoreCancelledTransfer() throws Exception {
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=pool.submit(()->decide(request(),"APPROVE"));
            var b=pool.submit(()->post("/v1/transfers/"+id+"/cancel",owner,"{\"expectedVersion\":2}"));
            assertThat(a.get().statusCode()).isIn(200,409);ok(b.get());
        }
        code(release("739184",3),409,"TRANSFER_STATE_CONFLICT");
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
    }

    @Test void historyIsBoundedNewestFirstAndDeletedActorDoesNotDeleteAudit() {
        UUID actor=f.user();String actorToken=jwt.issue(actor,Role.ADMIN).value();
        UUID previous=null;
        for(int i=0;i<22;i++) {
            UUID next=request();
            ok(decisionFor(id,next,previous,actorToken,"APPROVE",2,RESPONSE));
            previous=next;
        }
        jdbc.update("delete from app_user where id=?",actor);
        jdbc.update("""
                insert into review_transfer_view(transfer_id,transfer_version,sender_id,recipient_id,amount_minor,
                status,lane,risk_level,hold_reason,created_at,expires_at,intervention_status,intervention_mode,last_event_at)
                select id,version,user_id,recipient_id,amount_minor,status,lane,'HIGH',hold_reason,created_at,expires_at,
                'OPEN','AI',created_at from transfer where id=?
                """,id);
        var response=get("/v1/review/transfers/"+id,reviewer);ok(response);
        assertThat(JsonPath.<List<?>>read(response.body(),"$.manualReview.history")).hasSize(20);
        assertThat(JsonPath.<Boolean>read(response.body(),"$.manualReview.hasMore")).isTrue();
        assertThat(JsonPath.<String>read(response.body(),"$.manualReview.latest.id")).isEqualTo(previous.toString());
        assertThat(JsonPath.<Object>read(response.body(),"$.manualReview.latest.actorId")).isNull();
        assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(count("select count(*) from transfer_review_decision where transfer_id=?",id)).isEqualTo(22);
    }

    @Test void failedAuditInsertRollsBackCancellationDialogueAndOutbox() {
        UUID appeal=request();
        jdbc.execute("""
                create function p16_reject_audit() returns trigger language plpgsql as $$
                begin raise exception 'forced test audit rollback'; end $$;
                """);
        jdbc.execute("create trigger p16_test_audit before insert on transfer_review_decision for each row execute function p16_reject_audit()");
        long before=count("select count(*) from outbox_event");
        try {
            assertThat(decide(appeal,"CANCEL").statusCode()).isEqualTo(500);
            assertThat(jdbc.queryForObject("select status from transfer where id=?",String.class,id)).isEqualTo("HELD");
            assertThat(jdbc.queryForObject("select status from intervention where transfer_id=?",String.class,id)).isEqualTo("OPEN");
            assertThat(count("select count(*) from outbox_event")).isEqualTo(before);
            assertThat(count("select count(*) from transfer_review_decision where transfer_id=?",id)).isZero();
        } finally {
            jdbc.execute("drop trigger p16_test_audit on transfer_review_decision");
            jdbc.execute("drop function p16_reject_audit()");
        }
    }
}
