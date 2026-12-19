package com.invoca.insights.store;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** Feed ordering and event rules on hand-built rows, including ties that are rare or absent in the real data. */
class FeedOrderTest {

    private static CallStateRepository repoWith(String... inserts) throws Exception {
        SingleConnectionDataSource ds = new SingleConnectionDataSource("jdbc:h2:mem:feed" + System.nanoTime(), "sa", "", true);
        try (Connection c = ds.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ClassPathResource("schema.sql"));
        }
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        for (String sql : inserts) jdbc.update(sql);
        return new CallStateRepository(jdbc);
    }

    /** One call version; flags say whether it is the call's first version or the version where its outcome resolves. */
    private static String row(int seq, String call, String outcome, String updatedAt, boolean first, boolean resolution) {
        return "INSERT INTO call_versions (row_seq, call_id, started_at, ended_at, duration_seconds, caller_hash, "
                + "tracking_number, campaign_id, channel, location_id, answered, outcome, revenue, agent_id, updated_at, "
                + "is_first_version, is_resolution_version) VALUES (" + seq + ", '" + call + "', "
                + "TIMESTAMP WITH TIME ZONE '2026-09-01 10:00:00+00', TIMESTAMP WITH TIME ZONE '2026-09-01 10:01:00+00', 60, 'h', "
                + "'+1', NULL, 'direct', 'loc_01', TRUE, " + outcome + ", NULL, 'agt_1', "
                + "TIMESTAMP WITH TIME ZONE '" + updatedAt + "', " + first + ", " + resolution + ")";
    }

    private static final Instant LATE = Instant.parse("2026-12-01T00:00:00Z");

    @Test
    void eventsWithTheSameTimeAreOrderedByCallIdDescending() throws Exception {
        CallStateRepository repo = repoWith(
                row(1, "c_1", "'missed'", "2026-09-02 10:00:00+00", true, false),
                row(2, "c_3", "'missed'", "2026-09-02 10:00:00+00", true, false),
                row(3, "c_2", "'missed'", "2026-09-02 10:00:00+00", true, false));
        assertEquals(List.of("c_3", "c_2", "c_1"), repo.feed(LATE, CallFilter.NONE, 10).stream().map(FeedEvent::callId).toList());
    }

    @Test
    void aCallThatStartedWithAnOutcomeHasNoResolvedEventAndAPendingOneHasExactlyOne() throws Exception {
        CallStateRepository repo = repoWith(
                row(1, "c_known", "'booked'", "2026-09-02 10:00:00+00", true, false),
                row(2, "c_late", "NULL", "2026-09-02 11:00:00+00", true, false),
                row(3, "c_late", "'booked'", "2026-09-04 11:00:00+00", false, true));
        List<FeedEvent> events = repo.feed(LATE, CallFilter.NONE, 10);
        assertEquals(3, events.size());
        assertEquals(List.of("outcome_resolved", "call_received", "call_received"), events.stream().map(FeedEvent::type).toList());
        assertEquals("c_late", events.get(0).callId());
        // Both rows of c_late show its current state: booked.
        assertEquals("booked", events.get(1).callId().equals("c_late") ? events.get(1).outcome() : events.get(2).outcome());
    }

    @Test
    void anEventAtTheExactClockInstantIsVisible() throws Exception {
        CallStateRepository repo = repoWith(
                row(1, "c_late", "NULL", "2026-09-02 11:00:00+00", true, false),
                row(2, "c_late", "'booked'", "2026-09-04 11:00:00+00", false, true));
        assertEquals(1, repo.feed(Instant.parse("2026-09-02T11:00:00Z"), CallFilter.NONE, 10).size());
        assertEquals(0, repo.feed(Instant.parse("2026-09-02T10:59:59Z"), CallFilter.NONE, 10).size());
        assertEquals(2, repo.feed(Instant.parse("2026-09-04T11:00:00Z"), CallFilter.NONE, 10).size());
    }

    @Test
    void theResolutionIsTheFirstOutcomeEvenWhenLaterVersionsRepeatIt() throws Exception {
        CallStateRepository repo = repoWith(
                row(1, "c_x", "NULL", "2026-09-02 10:00:00+00", true, false),
                row(2, "c_x", "'not_qualified'", "2026-09-03 10:00:00+00", false, true),
                row(3, "c_x", "'not_qualified'", "2026-09-04 10:00:00+00", false, false));
        List<FeedEvent> events = repo.feed(LATE, CallFilter.NONE, 10);
        assertEquals(2, events.size());
        assertEquals(Instant.parse("2026-09-03T10:00:00Z"), events.get(0).eventTime());
    }

    @Test
    void aCallsOwnEventsAtTheSameTimeListTheResolutionFirst() throws Exception {
        // Not seen in the data, but the order must still be deterministic: type descending puts the resolution first.
        CallStateRepository repo = repoWith(
                row(1, "c_x", "NULL", "2026-09-02 10:00:00+00", true, false),
                row(2, "c_x", "'booked'", "2026-09-02 10:00:00+00", false, true));
        assertEquals(List.of("outcome_resolved", "call_received"), repo.feed(LATE, CallFilter.NONE, 10).stream().map(FeedEvent::type).toList());
    }

    @Test
    void anEventIsInvisibleUntilItsVersionIsVisible() throws Exception {
        CallStateRepository repo = repoWith(
                row(1, "c_late", "NULL", "2026-09-02 11:00:00+00", true, false),
                row(2, "c_late", "'booked'", "2026-09-04 11:00:00+00", false, true));
        assertEquals(0, repo.feed(Instant.parse("2026-09-02T10:59:59Z"), CallFilter.NONE, 10).size());
        assertEquals(List.of("call_received"), repo.feed(Instant.parse("2026-09-03T00:00:00Z"), CallFilter.NONE, 10).stream().map(FeedEvent::type).toList());
        assertEquals(2, repo.feed(Instant.parse("2026-09-04T11:00:00Z"), CallFilter.NONE, 10).size());
    }

    @Test
    void theLimitKeepsTheNewestEvents() throws Exception {
        CallStateRepository repo = repoWith(
                row(1, "c_1", "'missed'", "2026-09-02 10:00:00+00", true, false),
                row(2, "c_2", "'missed'", "2026-09-03 10:00:00+00", true, false),
                row(3, "c_3", "'missed'", "2026-09-04 10:00:00+00", true, false));
        assertEquals(List.of("c_3", "c_2"), repo.feed(LATE, CallFilter.NONE, 2).stream().map(FeedEvent::callId).toList());
    }
}
