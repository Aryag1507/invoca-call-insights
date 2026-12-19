package com.invoca.insights.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Compares the app with golden.json, which scripts/profile_data.py computes from the raw CSVs with pandas.
 * Covers AC-01.6 (no double count), AC-01.3/01.4 and AC-04.2 at every 6h asOf, plus per-channel counts at
 * sampled asOf values. Per-campaign counts are checked against the same samples.
 */
@SpringBootTest
@AutoConfigureMockMvc
class GoldenGridTest {

    private static final List<String> OUTCOMES =
            List.of("booked", "qualified_lead", "not_qualified", "missed", "voicemail", "pending");
    private static JsonNode golden;

    @Autowired MockMvc mvc;

    @BeforeAll
    static void load() throws Exception {
        try (InputStream in = GoldenGridTest.class.getResourceAsStream("/golden.json")) {
            golden = new ObjectMapper().readTree(in);
        }
    }

    private JsonNode dashboard(String asOf) throws Exception {
        String body = mvc.perform(get("/api/dashboard").param("asOf", asOf)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return new ObjectMapper().readTree(body);
    }

    @Test
    void clockBoundsMatchGolden() throws Exception {
        String body = mvc.perform(get("/api/meta")).andReturn().getResponse().getContentAsString();
        JsonNode meta = new ObjectMapper().readTree(body);
        assertEquals(golden.get("clock").get("min").asText(), meta.get("clock").get("min").asText());
        assertEquals(golden.get("clock").get("max").asText(), meta.get("clock").get("max").asText());
    }

    @Test
    void gridCoversTheWholeClockInclusively() {
        JsonNode grid = golden.get("grid");
        assertEquals(golden.get("clock").get("min").asText(), grid.get(0).get("asOf").asText());
        assertEquals(golden.get("clock").get("max").asText(), grid.get(grid.size() - 1).get("asOf").asText());
        assertEquals(5, golden.get("samples").size());
    }

    @Test
    void noDoubleCountOnSixHourGrid() throws Exception {
        assertEquals(248, golden.get("grid").size());
        for (JsonNode g : golden.get("grid")) {
            String asOf = g.get("asOf").asText();
            JsonNode d = dashboard(asOf);
            assertEquals(g.get("calls").asInt(), d.get("kpis").get("calls").asInt(), "calls at " + asOf);
            assertEquals(0, new BigDecimal(g.get("revenue").asText()).compareTo(d.get("kpis").get("bookedRevenue").decimalValue()),
                    "revenue at " + asOf);
            for (String o : OUTCOMES) {
                int sum = 0;
                for (JsonNode ch : d.get("channels")) sum += ch.get("outcomes").get(o).asInt();
                assertEquals(g.get("outcomes").get(o).asInt(), sum, o + " at " + asOf);
            }
            assertEquals(g.get("outcomes").get("booked").asInt(), d.get("kpis").get("bookedCount").asInt(),
                    "bookedCount at " + asOf);
        }
    }

    @Test
    void perChannelCountsMatchAtSampledAsOf() throws Exception {
        for (JsonNode s : golden.get("samples")) {
            String asOf = s.get("asOf").asText();
            JsonNode d = dashboard(asOf);
            assertEquals(s.get("channels").size(), d.get("channels").size(), "channel count at " + asOf);
            for (JsonNode ch : d.get("channels")) {
                JsonNode exp = s.get("channels").get(ch.get("channel").asText());
                assertEquals(exp.get("calls").asInt(), ch.get("calls").asInt(), ch.get("channel").asText() + " calls at " + asOf);
                for (String o : OUTCOMES) {
                    assertEquals(exp.get("outcomes").get(o).asInt(), ch.get("outcomes").get(o).asInt(),
                            ch.get("channel").asText() + " " + o + " at " + asOf);
                }
            }
        }
    }
    @Test
    void perCampaignCountsMatchAtSampledAsOf() throws Exception {
        for (JsonNode s : golden.get("samples")) {
            String asOf = s.get("asOf").asText();
            // Unattributed rows appear under several channels; the golden file holds them as one total.
            java.util.Map<String, int[]> seen = new java.util.HashMap<>();
            java.util.Map<String, int[]> outcomeTotals = new java.util.HashMap<>();
            for (JsonNode ch : dashboard(asOf).get("channels")) {
                for (JsonNode c : ch.get("campaigns")) {
                    String key = c.get("campaignId").isNull() ? "unattributed" : c.get("campaignId").asText();
                    int[] counts = outcomeTotals.computeIfAbsent(key, k -> new int[OUTCOMES.size()]);
                    for (int i = 0; i < OUTCOMES.size(); i++) counts[i] += c.get("outcomes").get(OUTCOMES.get(i)).asInt();
                    seen.computeIfAbsent(key, k -> new int[1])[0] += c.get("calls").asInt();
                }
            }
            for (var e : s.get("campaigns").properties()) {
                assertEquals(e.getValue().get("calls").asInt(), seen.get(e.getKey())[0], e.getKey() + " calls at " + asOf);
                for (int i = 0; i < OUTCOMES.size(); i++) {
                    assertEquals(e.getValue().get("outcomes").get(OUTCOMES.get(i)).asInt(), outcomeTotals.get(e.getKey())[i],
                            e.getKey() + " " + OUTCOMES.get(i) + " at " + asOf);
                }
            }
            // A campaign the golden file omits had no calls yet: the app must show it with zero calls.
            for (String key : seen.keySet()) {
                if (!s.get("campaigns").has(key)) assertEquals(0, seen.get(key)[0], key + " should have no calls at " + asOf);
            }
        }
    }


    @Test
    void filterCombinationsMatchGolden() throws Exception {
        JsonNode filters = golden.get("filters");
        assertTrue(filters.size() >= 12, "about a dozen combinations, including an empty one");
        boolean sawEmpty = false;
        for (JsonNode f : filters) {
            var req = get("/api/dashboard");
            for (var e : f.get("params").properties()) {
                if (e.getValue().isArray()) for (JsonNode v : e.getValue()) req.param(e.getKey(), v.asText());
                else req.param(e.getKey(), e.getValue().asText());
            }
            JsonNode d = new ObjectMapper().readTree(mvc.perform(req).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            String name = f.get("name").asText();
            assertEquals(f.get("calls").asInt(), d.get("kpis").get("calls").asInt(), name + " calls");
            assertEquals(0, new BigDecimal(f.get("revenue").asText()).compareTo(d.get("kpis").get("bookedRevenue").decimalValue()), name + " revenue");
            for (String o : OUTCOMES) {
                int sum = 0;
                for (JsonNode ch : d.get("channels")) sum += ch.get("outcomes").get(o).asInt();
                assertEquals(f.get("outcomes").get(o).asInt(), sum, name + " " + o);
            }
            sawEmpty |= f.get("calls").asInt() == 0;
        }
        assertTrue(sawEmpty, "the golden file must include an empty result");
    }

    @Test
    void localTimeBucketsMatchGolden() throws Exception {
        JsonNode windows = golden.get("buckets");
        assertEquals(2, windows.size());
        for (var w : windows.properties()) {
            for (String g : new String[] {"hour", "day"}) {
                JsonNode expected = w.getValue().get(g);
                assertTrue(expected.size() > 0, w.getKey() + " " + g);
                JsonNode d = new ObjectMapper().readTree(mvc.perform(get("/api/dashboard")
                        .param("from", w.getValue().get("from").asText()).param("to", w.getValue().get("to").asText())
                        .param("granularity", g)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
                int matched = 0;
                for (JsonNode b : d.get("timeseries").get("buckets")) {
                    String key = b.get("start").asText();
                    int want = expected.has(key) ? expected.get(key).asInt() : 0;
                    assertEquals(want, b.get("calls").asInt(), w.getKey() + " " + g + " " + key);
                    if (want > 0) matched++;
                }
                assertEquals(expected.size(), matched, w.getKey() + " " + g + ": every golden bucket must appear in the response");
            }
        }
    }
}
