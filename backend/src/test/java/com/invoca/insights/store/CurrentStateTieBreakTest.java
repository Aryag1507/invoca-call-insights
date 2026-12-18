package com.invoca.insights.store;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.invoca.insights.metrics.CallState;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** BR-1 on hand-built rows: latest updated_at wins; an exact tie goes to the later file row (AC-01.6). */
class CurrentStateTieBreakTest {

    private static CallStateRepository repoWith(String... inserts) throws Exception {
        SingleConnectionDataSource ds = new SingleConnectionDataSource("jdbc:h2:mem:tie" + System.nanoTime(), "sa", "", true);
        try (Connection c = ds.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ClassPathResource("schema.sql"));
        }
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        for (String sql : inserts) jdbc.update(sql);
        return new CallStateRepository(jdbc);
    }

    private static String row(int seq, String outcome, String updatedAt) {
        return "INSERT INTO call_versions (row_seq, call_id, started_at, ended_at, duration_seconds, caller_hash, "
                + "tracking_number, campaign_id, channel, location_id, answered, outcome, revenue, agent_id, updated_at) "
                + "VALUES (" + seq + ", 'c_1', TIMESTAMP WITH TIME ZONE '2026-09-01 10:00:00+00', "
                + "TIMESTAMP WITH TIME ZONE '2026-09-01 10:01:00+00', 60, 'h', '+1', NULL, 'direct', 'loc_01', TRUE, "
                + outcome + ", NULL, 'agt_1', TIMESTAMP WITH TIME ZONE '" + updatedAt + "')";
    }

    @Test
    void sameTimestampTieUsesRowSeq() throws Exception {
        CallStateRepository repo = repoWith(
                row(1, "'missed'", "2026-09-02 10:00:00+00"),
                row(2, "'voicemail'", "2026-09-02 10:00:00+00"));
        List<CallState> s = repo.currentState(Instant.parse("2026-09-02T10:00:00Z"));
        assertEquals(1, s.size());
        assertEquals("voicemail", s.get(0).outcome());
    }

    @Test
    void laterUpdatedAtBeatsLaterFilePosition() throws Exception {
        CallStateRepository repo = repoWith(
                row(1, "'booked'", "2026-09-03 10:00:00+00"),
                row(2, "NULL", "2026-09-01 10:30:00+00"));
        assertEquals("booked", repo.currentState(Instant.parse("2026-09-04T00:00:00Z")).get(0).outcome());
        assertEquals(null, repo.currentState(Instant.parse("2026-09-02T00:00:00Z")).get(0).outcome());
    }

    @Test
    void callWithNoVersionAtOrBeforeAsOfDoesNotExist() throws Exception {
        CallStateRepository repo = repoWith(row(1, "'missed'", "2026-09-02 10:00:00+00"));
        assertEquals(0, repo.currentState(Instant.parse("2026-09-02T09:59:59Z")).size());
    }
}
