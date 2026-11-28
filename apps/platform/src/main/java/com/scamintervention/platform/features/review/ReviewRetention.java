package com.scamintervention.platform.features.review;

import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReviewRetention {
    private final JdbcTemplate jdbc;
    public ReviewRetention(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    @Transactional(timeout=3)
    public int cleanup(Instant before) {
        jdbc.execute("SET LOCAL lock_timeout='200ms'");
        return jdbc.update("""
                delete from processed_event where (event_id,consumer) in
                (select event_id,consumer from processed_event where processed_at < ?
                 order by processed_at,event_id,consumer limit 1000 for update skip locked)
                """,Timestamp.from(before));
    }
}
