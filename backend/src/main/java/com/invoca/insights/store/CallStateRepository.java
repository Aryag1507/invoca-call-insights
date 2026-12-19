package com.invoca.insights.store;

import com.invoca.insights.metrics.CallState;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Reads call state from {@code call_versions}. The table keeps every version of every call; this class is where
 * a clock instant is turned into one row per call.
 */
@Repository
public class CallStateRepository {

    // Latest version per call with updated_at <= asOf, ties by row_seq. Filters are added after this dedup, so they
    // test each call's current state and never an old version.
    private static final String CURRENT_STATE = """
            SELECT call_id, campaign_id, channel, answered, outcome, revenue, started_at, location_id FROM (
              SELECT call_id, campaign_id, channel, answered, outcome, revenue, started_at, location_id,
                     ROW_NUMBER() OVER (PARTITION BY call_id ORDER BY updated_at DESC, row_seq DESC) rn
              FROM call_versions WHERE updated_at <= ?) WHERE rn = 1""";

    private final JdbcTemplate jdbc;

    /** Wired by Spring. */
    public CallStateRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The current state of every call that exists at {@code asOf}, unfiltered. */
    public List<CallState> currentState(Instant asOf) {
        return currentState(asOf, CallFilter.NONE);
    }

    /**
     * The current state of every call that exists at {@code asOf} and matches {@code filter}. For each call this is the
     * version with the greatest {@code updated_at <= asOf}, ties going to the later file row. A call with no version at
     * or before {@code asOf} does not exist yet, so an early instant yields an empty list. This is the single path every
     * dashboard panel reads from, so no panel can disagree with another about which calls are in scope.
     */
    public List<CallState> currentState(Instant asOf, CallFilter filter) {
        StringBuilder sql = new StringBuilder(CURRENT_STATE);
        List<Object> args = new ArrayList<>();
        args.add(utc(asOf));
        if (filter.from() != null) {
            sql.append(" AND started_at >= ?");
            args.add(utc(filter.from()));
        }
        if (filter.to() != null) {
            sql.append(" AND started_at < ?");
            args.add(utc(filter.to()));
        }
        if (!filter.channels().isEmpty()) {
            sql.append(" AND channel IN (").append(placeholders(filter.channels().size())).append(")");
            args.addAll(filter.channels());
        }
        valueOrNull(sql, args, "campaign_id", filter.campaigns(), CallFilter.UNATTRIBUTED);
        valueOrNull(sql, args, "outcome", filter.outcomes(), CallFilter.PENDING);
        return jdbc.query(sql.toString(),
                (rs, i) -> new CallState(rs.getString("call_id"), rs.getString("campaign_id"), rs.getString("channel"),
                        rs.getBoolean("answered"), rs.getString("outcome"), rs.getBigDecimal("revenue"),
                        rs.getObject("started_at", OffsetDateTime.class).toInstant(), rs.getString("location_id")),
                args.toArray());
    }

    /**
     * Adds {@code AND (column IN (...) OR column IS NULL)} for a filter whose values include one that means "empty".
     * Without that special value it is a plain IN list; with no values at all it adds nothing.
     */
    private static void valueOrNull(StringBuilder sql, List<Object> args, String column, List<String> values, String nullValue) {
        if (values.isEmpty()) return;
        List<String> real = values.stream().filter(v -> !v.equals(nullValue)).toList();
        boolean orNull = values.contains(nullValue);
        sql.append(" AND (");
        if (!real.isEmpty()) {
            sql.append(column).append(" IN (").append(placeholders(real.size())).append(")");
            args.addAll(real);
        }
        if (orNull) sql.append(real.isEmpty() ? "" : " OR ").append(column).append(" IS NULL");
        sql.append(")");
    }

    private static String placeholders(int n) {
        return String.join(",", Collections.nCopies(n, "?"));
    }

    private static OffsetDateTime utc(Instant t) {
        return OffsetDateTime.ofInstant(t, ZoneOffset.UTC);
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
