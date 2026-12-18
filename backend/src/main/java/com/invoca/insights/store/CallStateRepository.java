package com.invoca.insights.store;

import com.invoca.insights.metrics.CallState;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Reads call state from {@code call_versions}. The table keeps every version of every call; this class is where
 * a clock instant is turned into one row per call.
 */
@Repository
public class CallStateRepository {

    // Latest version per call with updated_at <= asOf, ties by row_seq. Filters will be applied after this dedup.
    private static final String CURRENT_STATE = """
            SELECT call_id, campaign_id, channel, answered, outcome, revenue FROM (
              SELECT call_id, campaign_id, channel, answered, outcome, revenue,
                     ROW_NUMBER() OVER (PARTITION BY call_id ORDER BY updated_at DESC, row_seq DESC) rn
              FROM call_versions WHERE updated_at <= ?) WHERE rn = 1""";

    private final JdbcTemplate jdbc;

    /** Wired by Spring. */
    public CallStateRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The current state of every call that exists at {@code asOf}: for each call, the version with the greatest
     * {@code updated_at <= asOf}, ties going to the later file row. A call with no version at or before {@code asOf}
     * does not exist yet, so an early instant yields an empty list.
     */
    public List<CallState> currentState(Instant asOf) {
        return jdbc.query(CURRENT_STATE,
                (rs, i) -> new CallState(rs.getString("call_id"), rs.getString("campaign_id"), rs.getString("channel"),
                        rs.getBoolean("answered"), rs.getString("outcome"), rs.getBigDecimal("revenue")),
                OffsetDateTime.ofInstant(asOf, ZoneOffset.UTC));
    }

    /** Earliest {@code updated_at}: the start of the as-of clock. */
    public Instant minUpdatedAt() {
        return instant("SELECT MIN(updated_at) FROM call_versions");
    }

    /** Latest {@code updated_at}: the end of the as-of clock and the default (FINAL) instant. */
    public Instant maxUpdatedAt() {
        return instant("SELECT MAX(updated_at) FROM call_versions");
    }

    /** Earliest call start time. */
    public Instant minStartedAt() {
        return instant("SELECT MIN(started_at) FROM call_versions");
    }

    /** Latest call start time. */
    public Instant maxStartedAt() {
        return instant("SELECT MAX(started_at) FROM call_versions");
    }

    /** Runs a single-value timestamp query and returns it as an {@link Instant}. */
    private Instant instant(String sql) {
        return jdbc.queryForObject(sql, OffsetDateTime.class).toInstant();
    }
}
