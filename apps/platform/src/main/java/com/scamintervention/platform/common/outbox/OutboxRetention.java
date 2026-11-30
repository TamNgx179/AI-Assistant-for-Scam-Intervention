package com.scamintervention.platform.common.outbox;

import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class OutboxRetention {
    private final JdbcTemplate jdbc;
    public OutboxRetention(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    @Transactional(timeout=3)
    public int cleanup(Instant before) {
        jdbc.execute("SET LOCAL lock_timeout='200ms'");
        return jdbc.update("""
                delete from outbox_event where id in
                (select id from outbox_event where status='SENT' and sent_at < ?
                 order by sent_at,id limit 1000 for update skip locked)
                """,Timestamp.from(before));
    }
}
