package com.scamintervention.platform.it;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;

final class WorkerFixtures {
    final JdbcTemplate jdbc;
    WorkerFixtures(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    UUID user() {
        UUID id=UUID.randomUUID();
        String account=Long.toString(ThreadLocalRandom.current().nextLong(1_000_000_000L,10_000_000_000L));
        jdbc.update("""
                insert into app_user(id,email,password_hash,role,balance_minor,created_at,updated_at,version,account_number)
                values (?,?,'x','USER',1000000,now(),now(),0,?)
                """,id,id+"@example.test",account);
        return id;
    }
    UUID transfer(String status,Instant created,Instant expires,long version) {
        UUID id=UUID.randomUUID(),sender=user(),recipient=user();
        boolean held="HELD".equals(status);
        boolean released="RELEASED".equals(status);
        jdbc.update("""
                insert into transfer(id,user_id,recipient_id,recipient_account_number,amount_minor,status,lane,
                risk_level,hold_reason,hold_mode,first_question,signals,idempotency_key,request_hash,
                expires_at,version,created_at,decided_at,released_at)
                values (?,?,?,'1234567891',10000,?,'GREY',?,?,?,?, '{}'::jsonb,?,'fixture',?,?,?,?,?)
                """,id,sender,recipient,status,held?"MEDIUM":null,held?"AI_RISK":null,held?"AI":null,
                held?"Verify independently":null,UUID.randomUUID(),ts(expires),version,ts(created),
                "ASSESSING".equals(status)?null:ts(created),released?ts(created):null);
        if (held) {
            jdbc.update("insert into intervention(transfer_id,status,mode,turn_seq,created_at) values (?,'OPEN','AI',1,?)",
                    id,ts(created));
            jdbc.update("insert into dialogue_turn(transfer_id,seq,question,source) values (?,1,'Verify independently','AI')",id);
        }
        return id;
    }
    Map<String,Object> event(UUID event,UUID id,long version,String type,Instant now) {
        String status=switch(type) {
            case "transfer.released" -> "RELEASED";
            case "transfer.cancelled" -> "CANCELLED";
            case "intervention.closed" -> "CLOSED";
            default -> "HELD";
        };
        return Map.of("eventId",event,"type",type,"schemaVersion",1,"transferId",id,
                "transferVersion",version,"occurredAt",now,
                "payload",Map.of("status",status,"lane","GREY","amountMinor",10000,"createdAt",now));
    }
    long count(String sql,Object...args) { return jdbc.queryForObject(sql,Long.class,args); }
    static Timestamp ts(Instant value) { return value==null?null:Timestamp.from(value); }
    static void await(BooleanSupplier condition) {
        long until=System.nanoTime()+java.time.Duration.ofSeconds(20).toNanos();
        boolean satisfied;
        while (!(satisfied=condition.getAsBoolean()) && System.nanoTime()<until) {
            try { Thread.sleep(25); } catch (InterruptedException e) { throw new AssertionError(e); }
        }
        assertThat(satisfied).as("condition within 20 seconds").isTrue();
    }
}
