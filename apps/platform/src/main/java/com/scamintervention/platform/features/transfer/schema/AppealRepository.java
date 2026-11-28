package com.scamintervention.platform.features.transfer.schema;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.scamintervention.platform.features.transfer.TransferAppeals.Appeal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AppealRepository {
    private final JdbcTemplate jdbc;
    public AppealRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    private static final String READ = """
            select a.id,a.transfer_id,a.requester_id,a.reason,a.requested_at,
            d.actor_id,d.action,d.reason as decision_reason,d.decided_at,d.transfer_version,
            d.before_status,d.after_status,d.approval_expires_at,
            t.status as current_status,t.expires_at as hold_expires_at
            from transfer_appeal a join transfer t on t.id=a.transfer_id
            left join transfer_appeal_decision d on d.transfer_id=a.transfer_id
            """;
    public Appeal get(UUID transfer) {
        return jdbc.query(READ+" where a.transfer_id=?", (rs,n)->map(rs),transfer).stream().findFirst().orElse(null);
    }
    public List<Appeal> list(boolean pending,int limit) {
        return jdbc.query(READ+" where d.transfer_id is "+(pending?"null":"not null")
                +" order by a.requested_at,a.id limit ?",(rs,n)->map(rs),limit);
    }
    public void request(UUID id,UUID transfer,UUID sender,String reason,Instant now) {
        jdbc.update("insert into transfer_appeal(id,transfer_id,requester_id,reason,requested_at) values (?,?,?,?,?)",
                id,transfer,sender,reason,Timestamp.from(now));
    }
    public void decide(UUID transfer,UUID actor,String action,String reason,long version,String before,String after,
            Instant now,Instant expires) {
        jdbc.update("""
                insert into transfer_appeal_decision(transfer_id,actor_id,action,reason,decided_at,transfer_version,
                before_status,after_status,approval_expires_at) values (?,?,?,?,?,?,?,?,?)
                """,transfer,actor,action,reason,Timestamp.from(now),version,before,after,expires==null?null:Timestamp.from(expires));
    }
    public boolean approved(UUID id,long version,Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from transfer_appeal_decision where transfer_id=? and action='APPROVE'
                and transfer_version=? and approval_expires_at>?)
                """,Boolean.class,id,version,Timestamp.from(now)));
    }
    private static Appeal map(ResultSet rs) throws SQLException {
        String action=rs.getString("action");
        return new Appeal(rs.getObject("id",UUID.class),rs.getObject("transfer_id",UUID.class),
                rs.getObject("requester_id",UUID.class),rs.getString("reason"),time(rs,"requested_at"),
                action==null?"PENDING":"RESOLVED",rs.getObject("actor_id",UUID.class),action,
                rs.getString("decision_reason"),time(rs,"decided_at"),
                action==null?null:rs.getLong("transfer_version"),rs.getString("before_status"),rs.getString("after_status"),
                time(rs,"approval_expires_at"),rs.getString("current_status"),time(rs,"hold_expires_at"));
    }
    private static Instant time(ResultSet rs,String column) throws SQLException {
        var value=rs.getTimestamp(column);return value==null?null:value.toInstant();
    }
}
