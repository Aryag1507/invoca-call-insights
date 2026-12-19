package com.invoca.insights.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Cost per booking and ROAS on the real CSVs. The expected numbers come from pandas (scripts/profile_data.py): spend is the
 * daily budget times the days in the window, and only attributed calls count toward bookings and revenue.
 */
@SpringBootTest
@AutoConfigureMockMvc
class EfficiencyAcceptanceTest {

    private static final String[] W60 = {"from", "2026-09-01T00:00:00Z", "to", "2026-10-31T00:00:00Z"};

    @Autowired MockMvc mvc;

    private JsonNode json(String... kv) throws Exception {
        MockHttpServletRequestBuilder b = get("/api/dashboard");
        for (int i = 0; i < kv.length; i += 2) b.param(kv[i], kv[i + 1]);
        return new ObjectMapper().readTree(mvc.perform(b).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static String[] with(String[] base, String... more) {
        String[] out = java.util.Arrays.copyOf(base, base.length + more.length);
        System.arraycopy(more, 0, out, base.length, more.length);
        return out;
    }

    private static JsonNode channel(JsonNode d, String name) {
        for (JsonNode ch : d.get("channels")) if (ch.get("channel").asText().equals(name)) return ch;
        return null;
    }

    private static JsonNode campaign(JsonNode d, String id) {
        for (JsonNode ch : d.get("channels")) {
            for (JsonNode c : ch.get("campaigns")) if (!c.get("campaignId").isNull() && c.get("campaignId").asText().equals(id)) return c;
        }
        return null;
    }

    private static void assertCostAndRoas(JsonNode row, String cost, double roas, String label) {
        assertEquals(0, new BigDecimal(cost).compareTo(row.get("costPerBooking").decimalValue()), label + " cost per booking");
        assertEquals(roas, Math.round(row.get("roas").asDouble() * 100) / 100.0, label + " ROAS");
    }

    private static void assertNa(JsonNode row, String label) {
        assertTrue(row.get("costPerBooking").isNull(), label + " cost per booking should be n/a");
        assertTrue(row.get("roas").isNull(), label + " ROAS should be n/a");
    }

    @Test
    void ac_10_2_campaignEfficiencyW60() throws Exception {
        JsonNode d = json(W60);
        assertCostAndRoas(campaign(d, "cmp_11"), "34.78", 9.86, "cmp_11");
        assertCostAndRoas(campaign(d, "cmp_07"), "257.14", 1.37, "cmp_07");
        assertEquals(0, new BigDecimal("2400").compareTo(campaign(d, "cmp_11").get("spend").decimalValue())); // $40 x 60 days
        assertEquals(0, new BigDecimal("3600").compareTo(campaign(d, "cmp_07").get("spend").decimalValue())); // $60 x 60 days
        assertCostAndRoas(campaign(d, "cmp_01"), "60.81", 5.65, "cmp_01");
        assertCostAndRoas(campaign(d, "cmp_02"), "117.65", 3.10, "cmp_02");
        assertCostAndRoas(campaign(d, "cmp_12"), "105.88", 3.38, "cmp_12");
    }

    @Test
    void ac_10_3_channelEfficiencyW60() throws Exception {
        JsonNode d = json(W60);
        assertCostAndRoas(channel(d, "referral"), "39.13", 9.07, "referral");
        assertCostAndRoas(channel(d, "paid_search"), "106.91", 3.31, "paid_search");
        assertCostAndRoas(channel(d, "social"), "133.33", 2.72, "social");
        assertCostAndRoas(channel(d, "display"), "234.15", 1.70, "display");
        assertEquals(0, new BigDecimal("58800").compareTo(channel(d, "paid_search").get("spend").decimalValue()));
    }

    @Test
    void zeroBudgetCampaignsAndOrganicDirectChannelsAreNull() throws Exception {
        JsonNode d = json(W60);
        for (String id : new String[] {"cmp_08", "cmp_09"}) {
            assertNa(campaign(d, id), id);
            assertEquals(0, BigDecimal.ZERO.compareTo(campaign(d, id).get("spend").decimalValue()), id + " spend");
        }
        for (String ch : new String[] {"organic", "direct"}) assertNa(channel(d, ch), ch);
    }

    @Test
    void ac_10_5_spendScalesWithTheWindow() throws Exception {
        BigDecimal d60 = campaign(json(W60), "cmp_11").get("spend").decimalValue();
        BigDecimal d30 = campaign(json("from", "2026-09-01T00:00:00Z", "to", "2026-10-01T00:00:00Z"), "cmp_11").get("spend").decimalValue();
        assertEquals(0, new BigDecimal("1200").compareTo(d30));
        assertEquals(0, d60.compareTo(d30.multiply(new BigDecimal(2))));
    }

    @Test
    void theWindowEndsAtTheClock() throws Exception {
        // W60 asked at 2026-10-01T00:00Z: only 30 days have happened, so half the spend.
        JsonNode d = json(with(W60, "asOf", "2026-10-01T00:00:00Z"));
        assertEquals(0, new BigDecimal("1200").compareTo(campaign(d, "cmp_11").get("spend").decimalValue()));
    }

    @Test
    void asOfBeforeFromGivesNa() throws Exception {
        JsonNode d = json("from", "2026-10-01T00:00:00Z", "to", "2026-10-31T00:00:00Z", "asOf", "2026-09-15T00:00:00Z");
        for (JsonNode ch : d.get("channels")) {
            assertEquals(0, BigDecimal.ZERO.compareTo(ch.get("spend").decimalValue()), ch.get("channel").asText());
            assertNa(ch, ch.get("channel").asText());
        }
    }

    @Test
    void anOpenRangeSpendsFromTheFirstCallToTheClock() throws Exception {
        // 2026-09-01T00:39:12Z to 2026-11-01T13:33:15Z is 61 days 12:54:03 = 5,316,843 seconds; $40 a day.
        BigDecimal expected = new BigDecimal("40").multiply(new BigDecimal(5_316_843)).divide(new BigDecimal(86_400), 2, java.math.RoundingMode.HALF_UP);
        assertEquals(0, expected.compareTo(campaign(json(), "cmp_11").get("spend").decimalValue()));
    }

    @Test
    void unattributedRowsHaveNoSpendAndNoEfficiency() throws Exception {
        int seen = 0;
        for (JsonNode ch : json(W60).get("channels")) {
            for (JsonNode c : ch.get("campaigns")) {
                if (c.get("campaignId").isNull()) {
                    assertEquals(0, BigDecimal.ZERO.compareTo(c.get("spend").decimalValue()));
                    assertNa(c, "Unattributed");
                    seen++;
                }
            }
        }
        assertTrue(seen > 0);
    }

    @Test
    void theOutcomeFilterChangesBookingsOnlyNeverSpend() throws Exception {
        JsonNode all = json(W60);
        JsonNode missed = json(with(W60, "outcome", "missed"));
        assertEquals(0, campaign(all, "cmp_11").get("spend").decimalValue().compareTo(campaign(missed, "cmp_11").get("spend").decimalValue()));
        // With outcome=missed no call is booked: the money is still spent, cost per booking is n/a and ROAS is 0.
        assertTrue(campaign(missed, "cmp_11").get("costPerBooking").isNull());
        assertTrue(campaign(missed, "cmp_11").get("roas").isNumber(), "ROAS is a real 0, not null");
        assertEquals(0.0, campaign(missed, "cmp_11").get("roas").asDouble());
        // Filtering to booked keeps every booking, so cost per booking is unchanged.
        assertCostAndRoas(campaign(json(with(W60, "outcome", "booked")), "cmp_11"), "34.78", 9.86, "cmp_11 booked only");
    }

    @Test
    void channelAndCampaignFiltersSelectWhichCampaignsCount() throws Exception {
        JsonNode referral = json(with(W60, "channel", "referral"));
        assertEquals(1, referral.get("channels").size());
        assertEquals(0, new BigDecimal("5400").compareTo(referral.get("channels").get(0).get("spend").decimalValue())); // $50 + $40, 60 days
        JsonNode one = json(with(W60, "campaign", "cmp_11"));
        assertEquals(0, new BigDecimal("2400").compareTo(one.get("channels").get(0).get("spend").decimalValue()), "only cmp_11 counts");
        assertNotNull(campaign(one, "cmp_11"));
    }

    @Test
    void aCampaignWithBudgetButNoCallsShowsItsSpend() throws Exception {
        // Early in the replay, cmp_07 has budget running but no calls yet.
        JsonNode d = json("asOf", "2026-09-01T06:00:00Z", "from", "2026-09-01T00:00:00Z", "to", "2026-09-02T00:00:00Z");
        JsonNode idle = campaign(d, "cmp_07");
        assertEquals(0, idle.get("calls").asInt());
        assertTrue(idle.get("spend").decimalValue().signum() > 0, "budget is spent even with no calls");
        assertTrue(idle.get("costPerBooking").isNull(), "no bookings to divide by");
        assertEquals(0.0, idle.get("roas").asDouble());
        assertTrue(idle.get("roas").isNumber(), "ROAS is a real 0 (money out, nothing back), not null");
    }
}
