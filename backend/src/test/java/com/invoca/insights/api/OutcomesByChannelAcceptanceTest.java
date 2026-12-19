package com.invoca.insights.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Acceptance tests on the real CSVs with literal expected numbers:
 * 5,000 calls at FINAL, the six outcome counts, per-channel call and booked counts, and the KPI strip figures.
 */
@SpringBootTest
@AutoConfigureMockMvc
class OutcomesByChannelAcceptanceTest {

    @Autowired MockMvc mvc;

    @Test
    void metaExposesClockAndCatalogs() throws Exception {
        mvc.perform(get("/api/meta"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clock.min").value("2026-09-01T00:39:37Z"))
                .andExpect(jsonPath("$.dataStart").value("2026-09-01T00:39:12Z"))
                .andExpect(jsonPath("$.dataEnd").value("2026-10-30T02:22:51Z"))
                .andExpect(jsonPath("$.outcomes.length()").value(6))
                .andExpect(jsonPath("$.clock.max").value("2026-11-01T13:33:15Z"))
                .andExpect(jsonPath("$.clock.default").value("2026-11-01T13:33:15Z"))
                .andExpect(jsonPath("$.campaigns.length()").value(12))
                .andExpect(jsonPath("$.locations.length()").value(8))
                .andExpect(jsonPath("$.channels.length()").value(6));
    }

    @Test
    void ac_01_1_finalTotalsAndOutcomes() throws Exception {
        mvc.perform(get("/api/dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kpis.calls").value(5000))
                .andExpect(jsonPath("$.channels[*].outcomes.not_qualified").value(org.hamcrest.Matchers.hasSize(6)));
        // overall outcome counts = sum over channels
        String body = mvc.perform(get("/api/dashboard")).andReturn().getResponse().getContentAsString();
        var root = new tools.jackson.databind.ObjectMapper().readTree(body);
        java.util.Map<String, Integer> sums = new java.util.HashMap<>();
        for (var ch : root.get("channels")) {
            ch.get("outcomes").properties().forEach(e -> sums.merge(e.getKey(), e.getValue().asInt(), Integer::sum));
        }
        org.junit.jupiter.api.Assertions.assertEquals(
                java.util.Map.of("not_qualified", 1620, "booked", 1204, "qualified_lead", 1080,
                        "missed", 686, "voicemail", 369, "pending", 41), sums);
    }

    @Test
    void ac_01_2_finalRevenue() throws Exception {
        mvc.perform(get("/api/dashboard"))
                .andExpect(jsonPath("$.kpis.bookedRevenue").value(432894.0));
    }

    @Test
    void ac_02_1_sixStatesSumToTotal() throws Exception {
        String body = mvc.perform(get("/api/dashboard")).andReturn().getResponse().getContentAsString();
        var root = new tools.jackson.databind.ObjectMapper().readTree(body);
        int all = 0;
        for (var ch : root.get("channels")) {
            int sum = 0;
            for (var v : ch.get("outcomes")) sum += v.asInt();
            org.junit.jupiter.api.Assertions.assertEquals(6, ch.get("outcomes").size());
            org.junit.jupiter.api.Assertions.assertEquals(ch.get("calls").asInt(), sum);
            all += sum;
        }
        org.junit.jupiter.api.Assertions.assertEquals(5000, all);
    }

    @Test
    void ac_02_2_channelCallsAndBooked() throws Exception {
        String body = mvc.perform(get("/api/dashboard")).andReturn().getResponse().getContentAsString();
        var root = new tools.jackson.databind.ObjectMapper().readTree(body);
        java.util.Map<String, int[]> expected = java.util.Map.of(
                "paid_search", new int[] {2344, 556}, "organic", new int[] {733, 201},
                "social", new int[] {613, 90}, "direct", new int[] {532, 171},
                "referral", new int[] {454, 145}, "display", new int[] {324, 41});
        int seen = 0;
        for (var ch : root.get("channels")) {
            int[] e = expected.get(ch.get("channel").asText());
            org.junit.jupiter.api.Assertions.assertNotNull(e, ch.get("channel").asText());
            org.junit.jupiter.api.Assertions.assertEquals(e[0], ch.get("calls").asInt());
            org.junit.jupiter.api.Assertions.assertEquals(e[1], ch.get("outcomes").get("booked").asInt());
            seen++;
        }
        org.junit.jupiter.api.Assertions.assertEquals(6, seen);
    }

    @Test
    void ac_04_1_kpiStrip() throws Exception {
        mvc.perform(get("/api/dashboard"))
                .andExpect(jsonPath("$.kpis.calls").value(5000))
                .andExpect(jsonPath("$.kpis.answerRate").value(org.hamcrest.Matchers.closeTo(0.789, 1e-9)))
                .andExpect(jsonPath("$.kpis.bookedCount").value(1204))
                .andExpect(jsonPath("$.kpis.bookedRate").value(org.hamcrest.Matchers.closeTo(0.2408, 1e-9)))
                .andExpect(jsonPath("$.kpis.qualifiedOrBetterRate").value(org.hamcrest.Matchers.closeTo(0.4568, 1e-9)))
                .andExpect(jsonPath("$.kpis.bookedRevenue").value(432894.0));
    }
}
