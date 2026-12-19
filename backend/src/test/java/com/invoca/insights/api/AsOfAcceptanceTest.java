package com.invoca.insights.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.invoca.insights.metrics.CallState;
import com.invoca.insights.store.CallStateRepository;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Acceptance tests for the as-of clock on the real CSVs: the call counts at fixed reference instants, c_000021 going from pending to booked, empty results before the first version, and 400 responses for
 * unusable instants.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AsOfAcceptanceTest {

    @Autowired MockMvc mvc;
    @Autowired CallStateRepository repo;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private JsonNode dashboard(String asOf) throws Exception {
        String body = mvc.perform(get("/api/dashboard").param("asOf", asOf)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return new ObjectMapper().readTree(body);
    }

    private static int pending(JsonNode d) {
        int n = 0;
        for (JsonNode ch : d.get("channels")) n += ch.get("outcomes").get("pending").asInt();
        return n;
    }

    private CallState call(String id, String asOf) {
        return repo.currentState(Instant.parse(asOf)).stream().filter(c -> c.callId().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void ac_01_3_c000021PendingThenBooked() throws Exception {
        assertEquals(3069, dashboard("2026-10-08T00:00:00Z").get("kpis").get("calls").asInt());
        CallState before = call("c_000021", "2026-10-08T00:00:00Z");
        assertEquals("pending", before.outcomeOrPending());
        assertEquals(null, before.revenue());

        assertEquals(3374, dashboard("2026-10-11T00:00:00Z").get("kpis").get("calls").asInt());
        CallState after = call("c_000021", "2026-10-11T00:00:00Z");
        assertEquals("booked", after.outcome());
        assertEquals(0, new java.math.BigDecimal("179.00").compareTo(after.revenue()));
    }

    @Test
    void ac_01_4_sep15Totals() throws Exception {
        JsonNode d = dashboard("2026-09-15T00:00:00Z");
        assertEquals(1175, d.get("kpis").get("calls").asInt());
        assertEquals(17, pending(d));
    }

    @Test
    void ac_01_5_beforeFirstVersionIsEmpty() throws Exception {
        JsonNode d = dashboard("2026-09-01T00:39:36Z");
        assertEquals(0, d.get("kpis").get("calls").asInt());
        for (JsonNode ch : d.get("channels")) assertEquals(0, ch.get("calls").asInt()); // zero rows, no calls anywhere
        mvc.perform(get("/api/dashboard").param("asOf", "2000-01-01T00:00:00Z"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.kpis.calls").value(0))
                .andExpect(jsonPath("$.kpis.answerRate").doesNotExist());
    }

    @Test
    void ac_01_6_noDoubleCountOnTheSixHourGrid() throws Exception {
        // Every 6 hours from the earliest update to the latest (inclusive): the total is the number of distinct calls with a
        // version at or before that instant, and the channel rows add up to it, so no call is counted twice or dropped.
        Instant end = repo.maxUpdatedAt();
        int checked = 0;
        for (Instant t = repo.minUpdatedAt(); !t.isAfter(end); t = t.plusSeconds(6 * 3600)) {
            checked += checkInstant(t);
        }
        checked += checkInstant(end);
        assertTrue(checked >= 248);
    }

    private int checkInstant(Instant t) throws Exception {
        JsonNode d = dashboard(t.toString());
        int distinct = jdbc.queryForObject("SELECT COUNT(DISTINCT call_id) FROM call_versions WHERE updated_at <= ?",
                Integer.class, java.time.OffsetDateTime.ofInstant(t, java.time.ZoneOffset.UTC));
        assertEquals(distinct, d.get("kpis").get("calls").asInt(), "calls at " + t);
        int channelSum = 0;
        for (JsonNode ch : d.get("channels")) channelSum += ch.get("calls").asInt();
        assertEquals(distinct, channelSum, "channel rows at " + t);
        return 1;
    }

    @Test
    void asOfAfterTheLastVersionEqualsFinal() throws Exception {
        assertEquals(5000, dashboard("2030-01-01T00:00:00Z").get("kpis").get("calls").asInt());
    }

    @Test
    void ac_04_2_kpisChangeWithAsOf() throws Exception {
        double early = dashboard("2026-09-15T00:00:00Z").get("kpis").get("bookedRevenue").asDouble();
        double late = dashboard("2026-10-11T00:00:00Z").get("kpis").get("bookedRevenue").asDouble();
        assertEquals(true, late > early);
    }

    @Test
    void echoesTheAsOfItUsed() throws Exception {
        mvc.perform(get("/api/dashboard").param("asOf", "2026-10-08T00:00:00Z"))
                .andExpect(jsonPath("$.asOf").value("2026-10-08T00:00:00Z"));
        mvc.perform(get("/api/dashboard")).andExpect(jsonPath("$.asOf").value("2026-11-01T13:33:15Z"));
    }

    @Test
    void asOfTooExtremeToRepresentIs400NotA500() throws Exception {
        for (String extreme : new String[] {"+999999999-12-31T23:59:59-18:00", "-999999999-01-01T00:00:00+18:00"}) {
            mvc.perform(get("/api/dashboard").param("asOf", extreme))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").isNotEmpty());
        }
    }

    @Test
    void unparseableAsOfIs400WithErrorMessage() throws Exception {
        mvc.perform(get("/api/dashboard").param("asOf", "garbage"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").isNotEmpty());
    }
}
