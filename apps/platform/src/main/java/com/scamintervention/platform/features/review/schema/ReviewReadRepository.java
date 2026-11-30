package com.scamintervention.platform.features.review.schema;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import com.scamintervention.platform.features.review.ReviewFilter;
import com.scamintervention.platform.features.review.ReviewCursor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("api")
public class ReviewReadRepository {
    private final JdbcTemplate jdbc;
    public ReviewReadRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Row(UUID id, long version, UUID sender, UUID recipient, long amount, String status,
            String lane, String risk, String holdReason, Instant created, Instant expires, Instant released,
            String interventionStatus, String interventionMode, String recommendation, String closeReason, Instant closedAt) { }
    public record Bucket(String status, String risk, long count) { }
    private record Query(String where, List<Object> args) { }

    public void boundStatementTime() { jdbc.execute("SET LOCAL statement_timeout = '2s'"); }

    public List<Row> list(ReviewFilter filter, ReviewCursor cursor, int size) {
        Query query = where(filter);
        String sql = "select v.* from review_transfer_view v" + query.where();
        var args = new ArrayList<>(query.args());
        if (cursor != null) {
            sql += " and (v.created_at,v.transfer_id) < (?,?)";
            args.add(Timestamp.from(cursor.createdAt()));
            args.add(cursor.id());
        }
        sql += " order by v.created_at desc,v.transfer_id desc limit ?";
        args.add(size);
        return jdbc.query(sql, (rs,n) -> row(rs), args.toArray());
    }

    public Row find(UUID id) {
        return jdbc.query("select v.* from review_transfer_view v where transfer_id=?",
                (rs,n) -> row(rs), id).stream().findFirst().orElse(null);
    }
    public long count(ReviewFilter filter) {
        Query q = where(filter);
        return jdbc.queryForObject("select count(*) from review_transfer_view v" + q.where(), Long.class, q.args().toArray());
    }
    public List<Bucket> buckets(ReviewFilter filter) {
        Query q = where(filter);
        return jdbc.query("select v.status,v.risk_level,count(*) as n from review_transfer_view v" + q.where()
                + " group by v.status,v.risk_level", (rs,n) -> new Bucket(rs.getString("status"),
                rs.getString("risk_level"), rs.getLong("n")), q.args().toArray());
    }
    public Instant asOf() {
        Timestamp value = jdbc.queryForObject("select max(last_event_at) from review_transfer_view", Timestamp.class);
        return value == null ? null : value.toInstant();
    }
    private static Query where(ReviewFilter f) {
        String sql = " where v.status in ('HELD','RELEASED','CANCELLED','EXPIRED')";
        var args = new ArrayList<Object>();
        if (f.status() != null) { sql += " and v.status=?"; args.add(f.status()); }
        if ("UNKNOWN".equals(f.risk())) sql += " and v.risk_level is null";
        else if (f.risk() != null) { sql += " and v.risk_level=?"; args.add(f.risk()); }
        if (f.from() != null) { sql += " and v.created_at>=?"; args.add(Timestamp.from(f.from())); }
        if (f.to() != null) { sql += " and v.created_at<?"; args.add(Timestamp.from(f.to())); }
        return new Query(sql, args);
    }
    private static Row row(ResultSet rs) throws SQLException {
        return new Row(rs.getObject("transfer_id",UUID.class), rs.getLong("transfer_version"),
                rs.getObject("sender_id",UUID.class), rs.getObject("recipient_id",UUID.class),
                rs.getLong("amount_minor"), rs.getString("status"), rs.getString("lane"),
                rs.getString("risk_level"), rs.getString("hold_reason"), instant(rs,"created_at"),
                instant(rs,"expires_at"), instant(rs,"released_at"), rs.getString("intervention_status"),
                rs.getString("intervention_mode"), rs.getString("recommendation"), rs.getString("close_reason"),
                instant(rs,"closed_at"));
    }
    private static Instant instant(ResultSet rs, String name) throws SQLException {
        Timestamp value=rs.getTimestamp(name); return value == null ? null : value.toInstant();
    }
}
