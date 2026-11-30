package com.scamintervention.platform.it;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.common.security.JwtService;
import com.scamintervention.platform.common.security.Role;
import com.scamintervention.platform.features.review.*;
import com.scamintervention.platform.features.review.schema.ReviewReadRepository;
import com.scamintervention.platform.features.transfer.TransferReviewDetails;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static com.scamintervention.platform.it.WorkerFixtures.*;

@ApiIntegrationTest
class ReviewReadIT {
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired JwtService jwt;
    @Autowired ReviewQueryService queries;
    @Autowired ReviewReadRepository rows;
    @Autowired TransactionTemplate transaction;
    WorkerFixtures f;
    String reviewer,admin,user;
    @BeforeEach void setup() {
        f=new WorkerFixtures(jdbc);
        // API context has no projector listener; isolate the review dataset without deleting domain data.
        jdbc.update("delete from review_transfer_view");
        reviewer=jwt.issue(f.user(),Role.REVIEWER).value();
        admin=jwt.issue(f.user(),Role.ADMIN).value();
        user=jwt.issue(f.user(),Role.USER).value();
    }
    UUID seed(String status,String risk,Instant time) {
        UUID id=f.transfer(status,time,time.plusSeconds(600),2);
        jdbc.update("""
                insert into review_transfer_view(transfer_id,transfer_version,sender_id,recipient_id,amount_minor,
                status,lane,risk_level,hold_reason,created_at,expires_at,released_at,intervention_status,
                intervention_mode,last_event_at)
                select id,version,user_id,recipient_id,amount_minor,status,lane,?,hold_reason,created_at,
                expires_at,released_at,case when status='HELD' then 'OPEN' end,
                case when status='HELD' then 'AI' end,created_at from transfer where id=?
                """,risk,id);
        return id;
    }
    HttpResponse<String> get(String path,String token) {
        var request=Http.get(port,path);
        return Http.send(token==null?request:Http.bearer(request,token));
    }
    HttpResponse<String> ok(String path) {
        var response=get(path,reviewer);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        return response;
    }
    static long number(String body,String path) { return ((Number)JsonPath.read(body,path)).longValue(); }
    static String value(String body,String path) { return JsonPath.read(body,path); }
    static void problem(HttpResponse<String> response,int status,String code) {
        AuthFlowIT.assertProblem(response,status,code);
        assertThat(response.body()).doesNotContain("password_hash","claim_id","request_hash","org.postgresql");
    }

    @Test void rolesAreEnforcedBeforeLookingUpAnyResourceAndMethodsCannotMutate() {
        UUID id=seed("HELD","HIGH",Instant.now());
        for(String path:List.of("/v1/review/transfers","/v1/review/stats","/v1/review/transfers/"+id,
                "/v1/review/transfers/"+UUID.randomUUID())) {
            assertThat(get(path,null).statusCode()).isEqualTo(401);
            assertThat(get(path,user).statusCode()).isEqualTo(403);
            if(!path.endsWith(id.toString()) && path.contains("/transfers/")) continue;
            assertThat(get(path,admin).statusCode()).as(path).isEqualTo(200);
        }
        for(String token:List.of(reviewer,admin)) for(String action:List.of("release","cancel")) {
            var response=Http.send(Http.authedPostJson(port,token,"/v1/transfers/"+id+"/"+action,
                    "{\"expectedVersion\":2,\"pin\":\"739184\"}"));
            assertThat(response.statusCode()).as(response.body()).isEqualTo(403);
        }
        assertThat(Http.send(Http.authedPostJson(port,reviewer,"/v1/review/transfers","{}")).statusCode()).isEqualTo(405);
    }

    @Test void tiedMicrosecondTimesPageExactlyOnceWithGlobalTotalAndBoundCursor() {
        Instant time=Instant.parse("2026-02-28T17:00:00.123456Z");
        List<UUID> ids=new ArrayList<>();
        for(int n=0;n<5;n++) ids.add(seed("HELD","HIGH",time));
        ids.sort(Comparator.comparing(UUID::toString).reversed());
        List<String> seen=new ArrayList<>();
        String cursor=null;
        for(int page=0;page<3;page++) {
            var response=ok("/v1/review/transfers?limit=2"+(cursor==null?"":"&cursor="+cursor));
            assertThat(number(response.body(),"$.total")).isEqualTo(5);
            seen.addAll(JsonPath.<List<String>>read(response.body(),"$.items[*].id"));
            cursor=value(response.body(),"$.nextCursor");
            if(page==0) {
                problem(get("/v1/review/transfers?limit=3&cursor="+cursor,reviewer),400,"REVIEW_CURSOR_INVALID");
                problem(get("/v1/review/transfers?limit=2&status=HELD&cursor="+cursor,reviewer),400,"REVIEW_CURSOR_INVALID");
            }
        }
        assertThat(cursor).isNull();
        assertThat(seen).containsExactlyElementsOf(ids.stream().map(UUID::toString).toList());
    }

    @Test void filtersAndStatsAgreeAndUnknownIsNotLow() {
        Instant first=Instant.parse("2024-02-28T17:00:00Z"),end=Instant.parse("2024-02-29T17:00:00Z");
        seed("RELEASED",null,first);
        seed("HELD","HIGH",first.plusNanos(1000));
        seed("CANCELLED","LOW",end);
        String filter="?from=2024-02-28T17:00:00Z&to=2024-02-29T17:00:00Z";
        var list=ok("/v1/review/transfers"+filter);
        var stats=ok("/v1/review/stats"+filter);
        assertThat(number(list.body(),"$.total")).isEqualTo(2);
        assertThat(number(stats.body(),"$.total")).isEqualTo(2);
        assertThat(number(stats.body(),"$.byStatus.EXPIRED")).isZero();
        assertThat(number(stats.body(),"$.byRisk.UNKNOWN")).isOne();
        assertThat(number(stats.body(),"$.byRisk.LOW")).isZero();
        for(String group:List.of("byStatus","byRisk")) {
            Map<String,Number> buckets=JsonPath.read(stats.body(),"$."+group);
            assertThat(buckets.values().stream().mapToLong(Number::longValue).sum()).isEqualTo(2);
        }
        assertThat(number(ok("/v1/review/transfers?risk=UNKNOWN").body(),"$.total")).isOne();
        assertThat(number(ok("/v1/review/stats?status=HELD&risk=HIGH").body(),"$.total")).isOne();
        for(String query:List.of("status=ASSESSING","risk=SAFE","from=2024-02-30T00:00:00Z",
                "from=2024-02-29","from=2024-02-29T00:00:00Z&to=2024-02-28T00:00:00Z")) {
            problem(get("/v1/review/transfers?"+query,reviewer),400,"REVIEW_FILTER_INVALID");
            problem(get("/v1/review/stats?"+query,reviewer),400,"REVIEW_FILTER_INVALID");
        }
        for(String limit:List.of("0","101","abc")) problem(get("/v1/review/transfers?limit="+limit,reviewer),400,"REVIEW_LIMIT_INVALID");
        for(String cursor:List.of("broken","x".repeat(513))) problem(get("/v1/review/transfers?cursor="+cursor,reviewer),400,"REVIEW_CURSOR_INVALID");
        problem(get("/v1/review/transfers/not-a-uuid",reviewer),400,"REVIEW_FILTER_INVALID");
    }

    @Test void emptyMetadataIsDistinctFromFilteredEmptyAndSourceOnlyIsNotFound() {
        String empty=ok("/v1/review/transfers").body();
        assertThat(number(empty,"$.total")).isZero();
        assertThat(value(empty,"$.asOf")).isNull();
        assertThat(value(empty,"$.generatedAt")).isNotBlank();
        UUID source=f.transfer("RELEASED",Instant.now(),null,2);
        problem(get("/v1/review/transfers/"+source,reviewer),404,"REVIEW_TRANSFER_NOT_FOUND");
        seed("RELEASED",null,Instant.now());
        String filtered=ok("/v1/review/transfers?status=HELD").body();
        assertThat(number(filtered,"$.total")).isZero();
        assertThat(value(filtered,"$.asOf")).isNotBlank();
        assertThat(number(ok("/v1/review/stats?status=HELD").body(),"$.total")).isZero();
    }

    @Test void detailIsSafeAndOrderedWithNoInFlightAnswerOrSecurityState() {
        UUID id=seed("HELD","HIGH",Instant.now());
        jdbc.update("update transfer set note='<script>scam</script>' where id=?",id);
        jdbc.update("""
                update dialogue_turn set question='<b>Verify</b>',answer='completed answer',
                completed_at=now(),claim_id=?,result='{"secret":"cached result"}'::jsonb where transfer_id=?
                """,UUID.randomUUID(),id);
        for(int n=2;n<=6;n++) jdbc.update("""
                insert into dialogue_turn(transfer_id,seq,question,source,answer,claim_id,claimed_at)
                values (?,?,'Next question','AI','private draft',?,now())
                """,id,n,UUID.randomUUID());
        String body=ok("/v1/review/transfers/"+id).body();
        assertThat(value(body,"$.current.note")).isEqualTo("<script>scam</script>");
        assertThat(JsonPath.<List<Integer>>read(body,"$.transcript[*].seq")).containsExactly(1,2,3,4,5,6);
        assertThat(value(body,"$.transcript[0].answer")).isEqualTo("completed answer");
        assertThat(value(body,"$.transcript[1].answer")).isNull();
        assertThat(body).doesNotContain("private draft","claimId","claim_id","password","pinHash","requestHash",
                "signals","result","cached result","accountNumber","balance","@example");
        Map<String,Object> turn=JsonPath.read(body,"$.transcript[0]");
        assertThat(turn.keySet()).containsExactlyInAnyOrder("seq","question","questionSource","answer","answeredAt");
        assertThat(new TransferReviewDetails.Turn(1,"secret question","AI","secret answer",null).toString()).doesNotContain("secret");
    }

    @Test void sourceAheadIncludesClosureAtEqualVersionAndCurrentTerminalState() {
        UUID id=seed("HELD","HIGH",Instant.now());
        assertThat(JsonPath.<Boolean>read(ok("/v1/review/transfers/"+id).body(),"$.sourceAhead")).isFalse();
        jdbc.update("update intervention set status='CLOSED',closed_at=now(),close_reason='AI',recommendation='RELEASE_OK' where transfer_id=?",id);
        String closed=ok("/v1/review/transfers/"+id).body();
        assertThat(JsonPath.<Boolean>read(closed,"$.sourceAhead")).isTrue();
        assertThat(number(closed,"$.current.version")).isEqualTo(number(closed,"$.projected.version"));
        jdbc.update("update transfer set status='RELEASED',version=3,released_at=now() where id=?",id);
        String newer=ok("/v1/review/transfers/"+id).body();
        assertThat(value(newer,"$.projected.status")).isEqualTo("HELD");
        assertThat(value(newer,"$.current.status")).isEqualTo("RELEASED");
        assertThat(value(ok("/v1/review/transfers").body(),"$.items[0].status")).isEqualTo("HELD");
    }

    @Test void ordinaryTransfersAndMissingOrRenamedActorsHaveSafeMetadata() {
        UUID id=seed("RELEASED",null,Instant.now());
        jdbc.update("update app_user set username='currentname' where id=(select sender_id from review_transfer_view where transfer_id=?)",id);
        jdbc.update("update review_transfer_view set recipient_id=null where transfer_id=?",id);
        String body=ok("/v1/review/transfers/"+id).body();
        assertThat(value(body,"$.projected.sender.username")).isEqualTo("currentname");
        assertThat(JsonPath.<Boolean>read(body,"$.projected.recipient.deleted")).isTrue();
        assertThat(value(body,"$.intervention")).isNull();
        assertThat(JsonPath.<List<?>>read(body,"$.transcript")).isEmpty();
    }

    @Test void allReviewReadsLeaveDomainAndMoneyUnchangedAndAvoidMutationRowLocks() throws Exception {
        UUID id=seed("HELD","HIGH",Instant.now());
        var before=domainSnapshot();
        try(var lock=dataSource.getConnection();var statement=lock.createStatement()) {
            lock.setAutoCommit(false);
            statement.execute("select id from transfer where id='"+id+"' for update");
            ok("/v1/review/transfers");
            ok("/v1/review/stats");
            ok("/v1/review/transfers/"+id);
            lock.rollback();
        }
        assertThat(domainSnapshot()).isEqualTo(before);
    }
    List<String> domainSnapshot() {
        List<String> result=new ArrayList<>();
        for(String table:List.of("transfer","intervention","dialogue_turn","app_user","outbox_event","review_transfer_view")) {
            result.addAll(jdbc.query("select row_to_json(t)::text from "+table+" t order by row_to_json(t)::text",(rs,n)->rs.getString(1)));
        }
        // Ledger rows are never touched; cover whichever ledger table this schema owns.
        result.addAll(jdbc.query("select row_to_json(t)::text from ledger_entry t order by row_to_json(t)::text",(rs,n)->rs.getString(1)));
        return result;
    }

    @Test void listKeepsOneSnapshotAcrossPageActorsCountAndAsOf() throws Exception {
        UUID id=seed("HELD","HIGH",Instant.parse("2026-01-01T00:00:00Z"));
        try(var lock=dataSource.getConnection();var statement=lock.createStatement();var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            lock.setAutoCommit(false);
            statement.execute("lock table app_user in access exclusive mode");
            var reading=pool.submit(() -> queries.list(ReviewFilter.parse(null,null,null,null),null,null));
            await(() -> f.count("select count(*) from pg_stat_activity where wait_event_type='Lock' and query like 'select%app_user%'")>0);
            jdbc.update("update review_transfer_view set status='RELEASED',last_event_at='2026-02-01T00:00:00Z' where transfer_id=?",id);
            lock.commit();
            var result=reading.get(5,TimeUnit.SECONDS);
            assertThat(result.items().getFirst().status()).isEqualTo("HELD");
            assertThat(result.asOf()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
            assertThat(result.total()).isOne();
            assertThat(queries.list(ReviewFilter.parse(null,null,null,null),null,null).items().getFirst().status()).isEqualTo("RELEASED");
        }
    }

    @Test void detailKeepsSourceOnTheSameSnapshotAsProjection() throws Exception {
        UUID id=seed("HELD","HIGH",Instant.now());
        try(var lock=dataSource.getConnection();var statement=lock.createStatement();var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            lock.setAutoCommit(false);
            statement.execute("lock table transfer in access exclusive mode");
            var reading=pool.submit(() -> queries.detail(id.toString()));
            await(() -> f.count("select count(*) from pg_stat_activity where wait_event_type='Lock' and query like '%from transfer where id=%'")>0);
            statement.execute("update transfer set status='RELEASED',version=3,released_at=now() where id='"+id+"'");
            lock.commit();
            var result=reading.get(5,TimeUnit.SECONDS);
            assertThat(result.current().status()).isEqualTo("HELD");
            assertThat(result.sourceAhead()).isFalse();
            assertThat(queries.detail(id.toString()).current().status()).isEqualTo("RELEASED");
        }
    }

    @Test void databaseReadTimeoutReturnsSafeUnavailableWithoutMutatingAnything() throws Exception {
        seed("HELD","HIGH",Instant.now());
        try(var lock=dataSource.getConnection();var statement=lock.createStatement()) {
            lock.setAutoCommit(false);
            statement.execute("lock table review_transfer_view in access exclusive mode");
            long started=System.nanoTime();
            problem(get("/v1/review/stats",reviewer),503,"REVIEW_UNAVAILABLE");
            assertThat(java.time.Duration.ofNanos(System.nanoTime()-started)).isLessThan(java.time.Duration.ofSeconds(5));
            lock.rollback();
        }
        assertThat(number(ok("/v1/review/stats").body(),"$.total")).isOne();
    }
}
