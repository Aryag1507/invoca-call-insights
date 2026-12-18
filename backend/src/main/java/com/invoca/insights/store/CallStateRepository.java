package com.invoca.insights.store;

import com.invoca.insights.metrics.CallState;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CallStateRepository {

    // BR-1: latest version per call with updated_at <= asOf, ties by row_seq.
    private static final String CURRENT_STATE = """
            SELECT call_id, campaign_id, channel, answered, outcome, revenue FROM (
              SELECT call_id, campaign_id, channel, answered, outcome, revenue,
                     ROW_NUMBER() OVER (PARTITION BY call_id ORDER BY updated_at DESC, row_seq DESC) rn
              FROM call_versions WHERE updated_at <= ?) WHERE rn = 1""";

    private final JdbcTemplate jdbc;

    public CallStateRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<CallState> currentState(Instant asOf) {
        return jdbc.query(CURRENT_STATE,
                (rs, i) -> new CallState(rs.getString("call_id"), rs.getString("campaign_id"), rs.getString("channel"),
                        rs.getBoolean("answered"), rs.getString("outcome"), rs.getBigDecimal("revenue")),
                OffsetDateTime.ofInstant(asOf, ZoneOffset.UTC));
    }

    public Instant minUpdatedAt() {
        return instant("SELECT MIN(updated_at) FROM call_versions");
    }

    public Instant maxUpdatedAt() {
        return instant("SELECT MAX(updated_at) FROM call_versions");
    }

    public Instant minStartedAt() {
        return instant("SELECT MIN(started_at) FROM call_versions");
    }

    public Instant maxStartedAt() {
        return instant("SELECT MAX(started_at) FROM call_versions");
    }

    private Instant instant(String sql) {
        return jdbc.queryForObject(sql, OffsetDateTime.class).toInstant();
    }
}
