package com.scamintervention.platform.it;

import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import static org.assertj.core.api.Assertions.assertThat;

@ApiIntegrationTest
class ManualReviewMigrationIT {
    @Autowired DataSource dataSource;
    @Test void v13UpgradeRetainsAllLegacyDecisionsAndOriginalApprovalBounds() throws Exception {
        String schema="migration_"+UUID.randomUUID().toString().replace("-","");
        try(var connection=dataSource.getConnection();var statement=connection.createStatement()) {
            statement.execute("create schema "+schema);
            try {
                statement.execute("set search_path to "+schema);
                statement.execute("create table app_user(id uuid primary key)");
                statement.execute("create table transfer(id uuid primary key,expires_at timestamptz)");
                ScriptUtils.executeSqlScript(connection,new ClassPathResource("db/migration/V13__transfer_appeals.sql"));
                statement.execute("insert into transfer values(gen_random_uuid(),now()+interval '60 seconds'),"
                        +"(gen_random_uuid(),now()),(gen_random_uuid(),now()),(gen_random_uuid(),now())");
                statement.execute("""
                        insert into transfer_appeal select gen_random_uuid(),id,null,'Legacy request reason',now() from transfer
                        """);
                statement.execute("""
                        insert into transfer_appeal_decision
                        select transfer_id,null,
                        case row_number() over(order by transfer_id) when 1 then 'APPROVE' when 2 then 'CANCEL' else 'REJECT' end,
                        'Legacy decision reason',now(),2,'HELD','HELD',
                        case when row_number() over(order by transfer_id)=1 then now()+interval '30 seconds' end
                        from transfer_appeal order by transfer_id limit 3
                        """);
                ScriptUtils.executeSqlScript(connection,new ClassPathResource("db/migration/V14__manual_transfer_review.sql"));
                try(var result=statement.executeQuery("""
                        select count(*) from transfer_review_decision n
                        join transfer_appeal_decision d on d.transfer_id=n.transfer_id
                        join transfer_appeal a on a.transfer_id=d.transfer_id
                        where n.id=a.id and n.action=d.action and n.reason=d.reason and n.decided_at=d.decided_at
                        and n.transfer_version=d.transfer_version and n.actor_id is null
                        and n.approval_expires_at is not distinct from d.approval_expires_at
                        and n.provenance='LEGACY'
                        """)) {
                    assertThat(result.next()).isTrue();assertThat(result.getInt(1)).isEqualTo(3);
                }
                try(var result=statement.executeQuery("select count(*) from transfer_appeal")) {
                    result.next();assertThat(result.getInt(1)).isEqualTo(4);
                }
            } finally {
                statement.execute("set search_path to public");
                statement.execute("drop schema "+schema+" cascade");
            }
        }
    }
}
