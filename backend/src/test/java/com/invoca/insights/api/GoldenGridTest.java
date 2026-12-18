package com.invoca.insights.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * sampled asOf values. The per-campaign part of the golden file is asserted from M3, when campaign rows exist.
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
}
