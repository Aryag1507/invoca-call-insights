package com.invoca.insights.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The load keeps all 5,411 rows and computes the event flags once: one first version per call, and 311
 * resolution versions. Includes a call whose file order differs from its time order, so a flag computed in
 * file order would be wrong.
 */
@SpringBootTest
class EventFlagsTest {

    @Autowired JdbcTemplate jdbc;

    @Test
    void everyRowIsKeptAndEachCallHasOneFirstVersion() {
        assertEquals(5411, jdbc.queryForObject("SELECT COUNT(*) FROM call_versions", Integer.class));
        assertEquals(5000, jdbc.queryForObject("SELECT COUNT(*) FROM call_versions WHERE is_first_version", Integer.class));
    }

    @Test
    void resolutionFlagMarks311CallsAndOnlyOnePerCall() {
        assertEquals(311, jdbc.queryForObject("SELECT COUNT(*) FROM call_versions WHERE is_resolution_version", Integer.class));
        assertEquals(311, jdbc.queryForObject(
                "SELECT COUNT(DISTINCT call_id) FROM call_versions WHERE is_resolution_version", Integer.class));
    }

    @Test
    void firstVersionIsChosenByUpdatedAtNotFilePosition() {
        // c_002078: the file row with the earlier updated_at (22:30:44Z) comes AFTER the later one (00:02:44Z).
        assertEquals(216, jdbc.queryForObject(
                "SELECT row_seq FROM call_versions WHERE call_id = 'c_002078' AND is_first_version", Integer.class));
    }

    @Test
    void theResolutionIsTheFirstVersionWithAnOutcomeNotALaterOne() {
        // c_000446: pending, then not_qualified at 05:42:26Z, then not_qualified again at 08:03:26Z. Six calls look like this.
        assertEquals("2026-09-27T05:42:26Z", jdbc.queryForObject(
                "SELECT FORMATDATETIME(updated_at AT TIME ZONE 'UTC', 'yyyy-MM-dd''T''HH:mm:ss''Z''') FROM call_versions "
                        + "WHERE call_id = 'c_000446' AND is_resolution_version", String.class));
    }

    @Test
    void c000021ResolvesAtItsBookedVersion() {
        assertEquals("2026-10-10T18:55:34Z", jdbc.queryForObject(
                "SELECT FORMATDATETIME(updated_at AT TIME ZONE 'UTC', 'yyyy-MM-dd''T''HH:mm:ss''Z''') FROM call_versions "
                        + "WHERE call_id = 'c_000021' AND is_resolution_version", String.class));
    }
}
