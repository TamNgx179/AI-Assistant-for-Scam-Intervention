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
class AppealIT {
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
    String path() { return "/v1/transfers/"+id+"/appeal"; }
    HttpResponse<String> get(String path,String token) { return Http.send(Http.bearer(Http.get(port,path),token)); }
    HttpResponse<String> post(String path,String token,String body) { return Http.send(Http.authedPostJson(port,token,path,body)); }
    HttpResponse<String> submit(String token) { return post(path(),token,"{\"reason\":\""+REASON+"\"}"); }
    UUID request() {
        var response=submit(owner); assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return UUID.fromString(JsonPath.read(response.body(),"$.id"));
    }
    HttpResponse<String> decision(UUID appeal,String token,String action,long version,String reason) {
        return post("/v1/review/transfers/"+id+"/appeal/decision",token,
                "{\"appealId\":\""+appeal+"\",\"expectedVersion\":"+version+",\"action\":\""+action+"\",\"reason\":\""+reason+"\"}");
    }
    HttpResponse<String> decide(UUID appeal,String action) { return decision(appeal,admin,action,2,RESPONSE); }
    void ok(HttpResponse<String> response) { assertThat(response.statusCode()).as(response.body()).isEqualTo(200); }
    long count(String sql,Object...args) { return f.count(sql,args); }
    long balance() { return count("select balance_minor from app_user where id=?",sender); }
    HttpResponse<String> release(String pin,long version) {
        return post("/v1/transfers/"+id+"/release",owner,"{\"expectedVersion\":"+version+",\"pin\":\""+pin+"\"}");
    }
    void code(HttpResponse<String> response,int status,String code) { AuthFlowIT.assertProblem(response,status,code); }

    @Test void customerOwnershipAndStaffDecisionRolesAreEnforced() {
        assertThat(Http.send(Http.postJson(port,path(),"{\"reason\":\""+REASON+"\"}")).statusCode()).isEqualTo(401);
        code(submit(other),404,"TRANSFER_NOT_FOUND");
        code(get(path(),other),404,"TRANSFER_NOT_FOUND");
        assertThat(submit(reviewer).statusCode()).isEqualTo(403);
        UUID appeal=request();
        for(String token:List.of(owner,other,reviewer)) assertThat(decision(appeal,token,"APPROVE",2,RESPONSE).statusCode()).isEqualTo(403);
        for(String token:List.of(owner,other)) assertThat(get("/v1/review/appeals",token).statusCode()).isEqualTo(403);
        ok(get("/v1/review/appeals",reviewer));ok(get("/v1/review/appeals",admin));
        assertThat(count("select count(*) from transfer_appeal_decision where transfer_id=?",id)).isZero();
    }

    @Test void requestReplayIsBoundedAndPrivateAndDifferentReasonCannotReplaceIt() {
        UUID appeal=request();ok(submit(owner));
        assertThat(count("select count(*) from transfer_appeal where transfer_id=?",id)).isOne();
        code(post(path(),owner,"{\"reason\":\"Một lý do khác hoàn toàn\"}"),409,"APPEAL_ALREADY_EXISTS");
        String response=get(path(),owner).body();
        assertThat(JsonPath.<String>read(response,"$.id")).isEqualTo(appeal.toString());
        assertThat(response).doesNotContain("actorId","password","claim","signals");
        assertThat(get(path(),owner).headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(post(path(),owner,"{\"reason\":\"ngắn\"}").statusCode()).isEqualTo(400);
        assertThat(post(path(),owner,"{\"reason\":\""+"x".repeat(501)+"\"}").statusCode()).isEqualTo(400);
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
                select d.approval_expires_at=t.expires_at from transfer_appeal_decision d join transfer t on t.id=d.transfer_id
                where t.id=?
                """,Boolean.class,id)).isTrue();
        jdbc.update("update transfer set version=version+1 where id=?",id);
        code(release("739184",3),409,"RELEASE_NOT_ALLOWED");
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
    }

    @Test void expiredApprovalAndExpiredOriginalHoldDoNotMoveMoney() {
        UUID appeal=request();ok(decide(appeal,"APPROVE"));
        jdbc.update("update transfer_appeal_decision set approval_expires_at=now()-interval '1 second' where transfer_id=?",id);
        code(release("739184",2),409,"RELEASE_NOT_ALLOWED");
        jdbc.update("update transfer set expires_at=now()-interval '1 second' where id=?",id);
        code(release("739184",2),409,"HOLD_EXPIRED");
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
    }

    @Test void adminCannotApproveExpiredOrStaleOrWrongRequest() {
        UUID appeal=request();
        code(decision(appeal,admin,"APPROVE",99,RESPONSE),409,"VERSION_CONFLICT");
        code(decision(UUID.randomUUID(),admin,"APPROVE",2,RESPONSE),409,"APPEAL_NOT_FOUND");
        jdbc.update("update transfer set expires_at=now()-interval '1 second' where id=?",id);
        code(decide(appeal,"APPROVE"),409,"HOLD_EXPIRED");
        code(decide(appeal,"CANCEL"),409,"HOLD_EXPIRED");
        ok(decide(appeal,"REJECT"));
        assertThat(count("select count(*) from transfer_appeal_decision where transfer_id=?",id)).isOne();
    }

    @Test void cancellationAuditsAndPublishesAdminReasonWithoutDebiting() {
        UUID appeal=request();long before=balance();
        ok(decide(appeal,"CANCEL"));ok(decide(appeal,"CANCEL"));
        assertThat(balance()).isEqualTo(before);
        assertThat(count("select count(*) from ledger_entry where transfer_id=?",id)).isZero();
        assertThat(jdbc.queryForObject("select status from transfer where id=?",String.class,id)).isEqualTo("CANCELLED");
        assertThat(count("select count(*) from outbox_event where type='transfer.cancelled' and payload->>'transferId'=? and payload->'payload'->>'reason'='ADMIN_REVIEW'",id.toString())).isOne();
        assertThat(jdbc.queryForObject("select before_status||'/'||after_status from transfer_appeal_decision where transfer_id=?",String.class,id)).isEqualTo("HELD/CANCELLED");
        code(decide(appeal,"APPROVE"),409,"APPEAL_ALREADY_RESOLVED");
        code(release("739184",3),409,"TRANSFER_STATE_CONFLICT");
    }

    @Test void competingAdminsCannotReplaceAnImmutableDecision() throws Exception {
        UUID appeal=request();
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=pool.submit(()->decide(appeal,"APPROVE"));
            var b=pool.submit(()->decide(appeal,"CANCEL"));
            assertThat(List.of(a.get().statusCode(),b.get().statusCode())).containsExactlyInAnyOrder(200,409);
        }
        assertThat(count("select count(*) from transfer_appeal_decision where transfer_id=?",id)).isOne();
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

    @Test void finalComplaintCanBeAnsweredButCannotReviveTransferAndInboxIsBounded() {
        UUID appeal=request();
        maintenance.expire(id,Instant.now().plusSeconds(700));
        code(decision(appeal,admin,"APPROVE",3,RESPONSE),409,"TRANSFER_STATE_CONFLICT");
        ok(decision(appeal,admin,"REJECT",3,RESPONSE));
        assertThat(get(path(),owner).body()).contains(RESPONSE).doesNotContain("actorId");
        var inbox=get("/v1/review/appeals?status=RESOLVED&limit=1",reviewer);ok(inbox);
        assertThat(JsonPath.<List<?>>read(inbox.body(),"$")).hasSizeLessThanOrEqualTo(1);
        for(String query:List.of("status=BAD","limit=0","limit=101")) assertThat(get("/v1/review/appeals?"+query,admin).statusCode()).isEqualTo(400);
        assertThat(decision(appeal,admin,"OTHER",3,RESPONSE).statusCode()).isEqualTo(400);
        assertThat(decision(appeal,admin,"REJECT",3,"short").statusCode()).isEqualTo(400);
    }

    @Test void failedAuditInsertRollsBackCancellationDialogueAndOutbox() {
        UUID appeal=request();
        jdbc.execute("""
                create function p16_reject_audit() returns trigger language plpgsql as $$
                begin raise exception 'forced test audit rollback'; end $$;
                """);
        jdbc.execute("create trigger p16_test_audit before insert on transfer_appeal_decision for each row execute function p16_reject_audit()");
        long before=count("select count(*) from outbox_event");
        try {
            assertThat(decide(appeal,"CANCEL").statusCode()).isEqualTo(500);
            assertThat(jdbc.queryForObject("select status from transfer where id=?",String.class,id)).isEqualTo("HELD");
            assertThat(jdbc.queryForObject("select status from intervention where transfer_id=?",String.class,id)).isEqualTo("OPEN");
            assertThat(count("select count(*) from outbox_event")).isEqualTo(before);
            assertThat(count("select count(*) from transfer_appeal_decision where transfer_id=?",id)).isZero();
        } finally {
            jdbc.execute("drop trigger p16_test_audit on transfer_appeal_decision");
            jdbc.execute("drop function p16_reject_audit()");
        }
    }
}
