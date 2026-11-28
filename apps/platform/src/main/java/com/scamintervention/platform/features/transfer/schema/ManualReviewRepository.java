package com.scamintervention.platform.features.transfer.schema;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.scamintervention.platform.features.transfer.ManualTransferReview.Decision;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ManualReviewRepository {
    private final JdbcTemplate jdbc;
    public ManualReviewRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public Decision command(UUID id) {
        return jdbc.query("select * from transfer_review_decision where id=?",(rs,n)->map(rs),id).stream().findFirst().orElse(null);
    }
    public List<Decision> history(UUID transfer,int limit) {
        return jdbc.query("select * from transfer_review_decision where transfer_id=? order by sequence desc limit ?",
                (rs,n)->map(rs),transfer,limit);
    }
    public void append(Decision d) {
        jdbc.update("""
                insert into transfer_review_decision(id,transfer_id,actor_id,action,reason,decided_at,transfer_version,
                before_status,after_status,approval_expires_at,previous_decision_id,provenance)
                values (?,?,?,?,?,?,?,?,?,?,?,?)
                """,d.id(),d.transferId(),d.actorId(),d.action(),d.reason(),Timestamp.from(d.decidedAt()),
                d.transferVersion(),d.beforeStatus(),d.afterStatus(),stamp(d.approvalExpiresAt()),d.previousDecisionId(),d.provenance());
    }
    public boolean approved(UUID id,long version,Instant now) {
        var latest=history(id,1);
        return !latest.isEmpty() && latest.getFirst().action().equals("APPROVE")
                && latest.getFirst().transferVersion()==version && now.isBefore(latest.getFirst().approvalExpiresAt());
    }
    private static Timestamp stamp(Instant value) { return value==null?null:Timestamp.from(value); }
    private static Instant time(ResultSet rs,String name) throws SQLException {
        var value=rs.getTimestamp(name);return value==null?null:value.toInstant();
    }
    private static Decision map(ResultSet rs) throws SQLException {
        return new Decision(rs.getObject("id",UUID.class),rs.getObject("transfer_id",UUID.class),
                rs.getObject("actor_id",UUID.class),rs.getString("action"),rs.getString("reason"),time(rs,"decided_at"),
                rs.getLong("transfer_version"),rs.getString("before_status"),rs.getString("after_status"),
                time(rs,"approval_expires_at"),rs.getObject("previous_decision_id",UUID.class),rs.getString("provenance"));
    }
}
