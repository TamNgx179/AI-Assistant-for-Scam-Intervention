package com.scamintervention.platform.it;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** Executes the actual migration in an isolated schema containing pre-P14 held transfers. */
@ApiIntegrationTest
class InterventionMigrationIT {
    @Autowired DataSource dataSource;

    @Test void oldHeldTransfersReceiveTheirOriginalQuestionAndMode() throws Exception {
        String schema = "migration_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("create schema " + schema);
            try {
                statement.execute("set search_path to " + schema);
                statement.execute("create table transfer(id uuid primary key, status text, hold_mode text, first_question text, decided_at timestamptz)");
                statement.execute("insert into transfer values (gen_random_uuid(),'HELD','AI','Original AI question',now()),"
                        + "(gen_random_uuid(),'HELD','SCRIPTED','Original fallback question',now()),"
                        + "(gen_random_uuid(),'RELEASED',null,null,now())");
                ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V10__intervention.sql"));
                try (var result = statement.executeQuery("select count(*) from intervention i join dialogue_turn d "
                        + "on d.transfer_id=i.transfer_id join transfer t on t.id=i.transfer_id "
                        + "where i.status='OPEN' and i.turn_seq=1 and d.question=t.first_question and d.source=t.hold_mode")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isEqualTo(2);
                }
            } finally {
                statement.execute("set search_path to public");
                statement.execute("drop schema " + schema + " cascade");
            }
        }
    }
}
