package com.scamintervention.platform.worker;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Fail before starting consumers if the API has not completed the required migration. */
@Component
@Profile("worker")
public class WorkerSchemaGuard implements SmartInitializingSingleton {
    private final JdbcTemplate jdbc;
    public WorkerSchemaGuard(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    @Override public void afterSingletonsInstantiated() {
        Boolean ready=jdbc.queryForObject("""
                select to_regclass('review_transfer_view') is not null
                   and to_regclass('processed_event') is not null
                   and to_regclass('shedlock') is not null
                   and exists(select 1 from information_schema.columns
                       where table_schema=current_schema() and table_name='intervention'
                       and column_name='expiry_warning_queued_at')
                """,Boolean.class);
        if (!Boolean.TRUE.equals(ready)) {
            throw new IllegalStateException("Worker schema is not ready. Run API migrations through V12 before starting worker.");
        }
    }
}
