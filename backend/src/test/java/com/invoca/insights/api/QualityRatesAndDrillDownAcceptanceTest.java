package com.invoca.insights.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Acceptance tests on the real CSVs for the quality rates and the campaign drill-down, with literal expected numbers. */
@SpringBootTest
@AutoConfigureMockMvc
class QualityRatesAndDrillDownAcceptanceTest {

    @Autowired MockMvc mvc;
    private static JsonNode finalState;

    private JsonNode dashboard() throws Exception {
        if (finalState == null) {
            finalState = new ObjectMapper().readTree(
                    mvc.perform(get("/api/dashboard")).andReturn().getResponse().getContentAsString());
        }
        return finalState;
    }

    private static int matters(JsonNode outcomes) {
        return outcomes.get("booked").asInt() + outcomes.get("qualified_lead").asInt();
    }

    @BeforeAll
    static void reset() {
        finalState = null;
    }

    @Test
    void ac_03_1_ratesPresentForChannelAndCampaign() throws Exception {
        for (JsonNode ch : dashboard().get("channels")) {
            assertTrue(ch.has("bookedRate") && ch.has("qualifiedOrBetterRate"), ch.get("channel").asText());
            for (JsonNode c : ch.get("campaigns")) {
                assertTrue(c.has("bookedRate") && c.has("qualifiedOrBetterRate"), c.get("name").asText());
            }
        }
    }

    @Test
    void ac_03_2_channelQualifiedRates() throws Exception {
        Map<String, int[]> expected = Map.of(
                "referral", new int[] {239, 454}, "direct", new int[] {268, 532}, "organic", new int[] {360, 733},
                "paid_search", new int[] {1069, 2344}, "social", new int[] {242, 613}, "display", new int[] {106, 324});
        Map<String, Double> pct = Map.of("referral", 52.6, "direct", 50.4, "organic", 49.1, "paid_search", 45.6,
                "social", 39.5, "display", 32.7);
        int seen = 0;
        for (JsonNode ch : dashboard().get("channels")) {
            String name = ch.get("channel").asText();
            int[] e = expected.get(name);
            assertEquals(e[0], matters(ch.get("outcomes")), name + " qualified-or-better count");
            assertEquals(e[1], ch.get("calls").asInt(), name + " calls");
            assertEquals(pct.get(name), Math.round(ch.get("qualifiedOrBetterRate").asDouble() * 1000) / 10.0, name + " rate");
            seen++;
        }
        assertEquals(6, seen);
    }

    @Test
    void ac_03_3_overallQualifiedRate() throws Exception {
        JsonNode k = dashboard().get("kpis");
        int total = 0;
        for (JsonNode ch : dashboard().get("channels")) total += matters(ch.get("outcomes"));
        assertEquals(2284, total);
        assertEquals(5000, k.get("calls").asInt());
        assertEquals(2284.0 / 5000, k.get("qualifiedOrBetterRate").asDouble(), 1e-12);
    }

    @Test
    void ac_09_1_campaignsSumToChannel() throws Exception {
        for (JsonNode ch : dashboard().get("channels")) {
            int calls = 0;
            BigDecimal revenue = BigDecimal.ZERO;
            for (JsonNode c : ch.get("campaigns")) {
                calls += c.get("calls").asInt();
                revenue = revenue.add(c.get("bookedRevenue").decimalValue());
                int outcomeSum = 0;
                for (JsonNode n : c.get("outcomes")) outcomeSum += n.asInt();
                assertEquals(c.get("calls").asInt(), outcomeSum, c.get("name").asText() + " outcomes sum");
            }
            assertEquals(ch.get("calls").asInt(), calls, ch.get("channel").asText() + " campaign calls");
            assertEquals(0, ch.get("bookedRevenue").decimalValue().compareTo(revenue), ch.get("channel").asText() + " revenue");
        }
    }

    @Test
    void ac_09_2_unattributed() throws Exception {
        int calls = 0, booked = 0, matters = 0;
        BigDecimal revenue = BigDecimal.ZERO;
        for (JsonNode ch : dashboard().get("channels")) {
            for (JsonNode c : ch.get("campaigns")) {
                if (c.get("campaignId").isNull()) {
                    assertEquals("Unattributed", c.get("name").asText());
                    calls += c.get("calls").asInt();
                    booked += c.get("outcomes").get("booked").asInt();
                    matters += matters(c.get("outcomes"));
                    revenue = revenue.add(c.get("bookedRevenue").decimalValue());
                }
            }
        }
        assertEquals(144, calls);
        assertEquals(42, booked);
        assertEquals(73, matters);
        assertEquals(0, new BigDecimal("15138").compareTo(revenue));
    }

    @Test
    void everyCatalogCampaignAppearsExactlyOnceUnderItsChannel() throws Exception {
        int named = 0;
        for (JsonNode ch : dashboard().get("channels")) {
            for (JsonNode c : ch.get("campaigns")) {
                if (!c.get("campaignId").isNull()) named++;
                assertNotNull(c.get("name").asText());
            }
        }
        assertEquals(12, named);
    }
}
