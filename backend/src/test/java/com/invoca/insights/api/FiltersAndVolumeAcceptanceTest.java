package com.invoca.insights.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.invoca.insights.store.CallFilter;
import com.invoca.insights.store.CallStateRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Filters and the volume series on the real CSVs, with literal expected numbers. */
@SpringBootTest
@AutoConfigureMockMvc
class FiltersAndVolumeAcceptanceTest {

    @Autowired MockMvc mvc;
    @Autowired CallStateRepository repo;

    private JsonNode json(MockHttpServletRequestBuilder req) throws Exception {
        return new ObjectMapper().readTree(mvc.perform(req).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static MockHttpServletRequestBuilder dash(String... kv) {
        MockHttpServletRequestBuilder b = get("/api/dashboard");
        for (int i = 0; i < kv.length; i += 2) b.param(kv[i], kv[i + 1]);
        return b;
    }

    private static int calls(JsonNode d) {
        return d.get("kpis").get("calls").asInt();
    }

    private static int sumBuckets(JsonNode d) {
        int n = 0;
        for (JsonNode b : d.get("timeseries").get("buckets")) n += b.get("calls").asInt();
        return n;
    }

    private static int sumChannels(JsonNode d) {
        int n = 0;
        for (JsonNode c : d.get("channels")) n += c.get("calls").asInt();
        return n;
    }

    private static int qualified(JsonNode d) {
        int n = 0;
        for (JsonNode c : d.get("channels")) n += c.get("outcomes").get("booked").asInt() + c.get("outcomes").get("qualified_lead").asInt();
        return n;
    }

    @Test
    void ac_05_3_oct1to8() throws Exception {
        JsonNode d = json(dash("from", "2026-10-01T00:00:00Z", "to", "2026-10-08T00:00:00Z"));
        assertEquals(550, calls(d));
        assertEquals(129, d.get("kpis").get("bookedCount").asInt());
        assertEquals(241, qualified(d));
    }

    @Test
    void ac_05_4_channelOutcomeCombo() throws Exception {
        assertEquals(2344, calls(json(dash("channel", "paid_search"))));
        assertEquals(1204, calls(json(dash("outcome", "booked"))));
        assertEquals(556, calls(json(dash("channel", "paid_search", "outcome", "booked"))));
    }

    @Test
    void filtersCombineWithAnd() throws Exception {
        // paid_search campaigns have a different channel from cmp_08 (organic): the AND of the two is empty.
        assertEquals(0, calls(json(dash("channel", "paid_search", "campaign", "cmp_08"))));
        // Within one filter, several values are an OR.
        int two = calls(json(dash("channel", "paid_search", "channel", "organic")));
        assertEquals(2344 + 733, two);
        assertEquals(1204 + 41, calls(json(dash("outcome", "booked", "outcome", "pending"))));
        // Range AND channel AND outcome is never larger than any one of them.
        int combined = calls(json(dash("from", "2026-10-01T00:00:00Z", "to", "2026-10-08T00:00:00Z",
                "channel", "paid_search", "outcome", "booked")));
        assertTrue(combined > 0 && combined < 129 && combined < 556);
    }

    @Test
    void unattributedAndPendingAreFilterValues() throws Exception {
        assertEquals(144, calls(json(dash("campaign", "unattributed"))));
        assertEquals(41, calls(json(dash("outcome", "pending"))));
        int cmp01 = calls(json(dash("campaign", "cmp_01")));
        assertEquals(cmp01 + 144, calls(json(dash("campaign", "cmp_01", "campaign", "unattributed"))));
    }

    @Test
    void filtersApplyToTheCurrentStateAtAsOfNotToAnOldVersion() {
        // c_000021 is pending until 2026-10-10T18:55:34Z, then booked.
        CallFilter pending = new CallFilter(null, null, List.of(), List.of(), List.of("pending"));
        CallFilter booked = new CallFilter(null, null, List.of(), List.of(), List.of("booked"));
        Instant before = Instant.parse("2026-10-08T00:00:00Z");
        Instant after = Instant.parse("2026-10-11T00:00:00Z");
        assertTrue(repo.currentState(before, pending).stream().anyMatch(c -> c.callId().equals("c_000021")));
        assertTrue(repo.currentState(before, booked).stream().noneMatch(c -> c.callId().equals("c_000021")));
        assertTrue(repo.currentState(after, pending).stream().noneMatch(c -> c.callId().equals("c_000021")));
        assertTrue(repo.currentState(after, booked).stream().anyMatch(c -> c.callId().equals("c_000021")));
    }

    @Test
    void emptyResultHasZeroCallsAndNullRates() throws Exception {
        mvc.perform(dash("channel", "paid_search", "campaign", "cmp_08"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kpis.calls").value(0))
                .andExpect(jsonPath("$.kpis.answerRate").doesNotExist())
                .andExpect(jsonPath("$.kpis.bookedRate").doesNotExist())
                .andExpect(jsonPath("$.kpis.qualifiedOrBetterRate").doesNotExist())
                .andExpect(jsonPath("$.channels.length()").value(0))
                .andExpect(jsonPath("$.timeseries.buckets.length()").value(0));
    }

    @Test
    void onePathDrivesAllPanels() throws Exception {
        for (String g : new String[] {"hour", "day"}) {
            JsonNode d = json(dash("from", "2026-10-01T00:00:00Z", "to", "2026-10-08T00:00:00Z", "channel", "paid_search",
                    "channel", "social", "granularity", g));
            assertEquals(calls(d), sumChannels(d), g);
            assertEquals(calls(d), sumBuckets(d), g);
            assertEquals(g, d.get("timeseries").get("granularity").asText());
        }
    }

    @Test
    void bucketSumEqualsFilteredTotal() throws Exception {
        String[][] ranges = {
            {"from", "2026-10-23T02:22:51Z", "to", "2026-10-30T02:22:52Z"},   // Last 7 days at the end of the data
            {"to", "2026-10-30T02:22:52Z"},                                   // All time
            {"from", "2026-09-01T00:00:00Z", "to", "2026-10-31T00:00:00Z"},   // W60
        };
        for (String[] r : ranges) {
            for (String g : new String[] {"hour", "day"}) {
                String[] args = java.util.Arrays.copyOf(r, r.length + 2);
                args[r.length] = "granularity";
                args[r.length + 1] = g;
                JsonNode d = json(dash(args));
                assertEquals(calls(d), sumBuckets(d), String.join(",", args));
                assertTrue(calls(d) > 0);
            }
        }
        assertEquals(5000, sumBuckets(json(dash("granularity", "day"))));
    }

    @Test
    void ac_06_4_partialDays() throws Exception {
        JsonNode d = json(dash("granularity", "day"));
        JsonNode aug31 = null, oct29 = null;
        for (JsonNode b : d.get("timeseries").get("buckets")) {
            if (b.get("start").asText().equals("2026-08-31")) aug31 = b;
            if (b.get("start").asText().equals("2026-10-29")) oct29 = b;
        }
        assertEquals(5, aug31.get("calls").asInt());
        assertTrue(aug31.get("partial").asBoolean());
        assertEquals(false, oct29.get("partial").asBoolean());
        // Local days end on 2026-10-29: there is no 2026-10-30 bucket, even when the range ends just after the last call
        // (which is what the UI's All time preset sends).
        for (JsonNode b : d.get("timeseries").get("buckets")) assertTrue(!b.get("start").asText().equals("2026-10-30"));
        JsonNode allTime = json(dash("granularity", "day", "to", "2026-10-30T02:22:52Z"));
        JsonNode buckets = allTime.get("timeseries").get("buckets");
        assertEquals("2026-10-29", buckets.get(buckets.size() - 1).get("start").asText());
        assertEquals(60, buckets.size());
    }

    @Test
    void echoesTheRangeAndDefaultsGranularityToHour() throws Exception {
        JsonNode d = json(dash("from", "2026-10-01T00:00:00Z", "to", "2026-10-02T00:00:00Z"));
        assertEquals("2026-10-01T00:00:00Z", d.get("range").get("from").asText());
        assertEquals("2026-10-02T00:00:00Z", d.get("range").get("to").asText());
        assertEquals("hour", d.get("timeseries").get("granularity").asText());
        JsonNode all = json(dash());
        assertTrue(all.get("range").get("from").isNull() && all.get("range").get("to").isNull());
    }

    @Test
    void badFilterInputIs400WithAnErrorMessage() throws Exception {
        String[][] bad = {
            {"from", "2026-10-08T00:00:00Z", "to", "2026-10-01T00:00:00Z"},
            {"from", "yesterday"}, {"to", "2026-13-01T00:00:00Z"},
            {"outcome", "won"}, {"granularity", "week"}, {"channel", "telepathy"}, {"campaign", "cmp_99"},
        };
        for (String[] kv : bad) {
            mvc.perform(dash(kv)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").isNotEmpty());
        }
    }

    @Test
    void fromIsInclusiveAndToIsExclusiveAtTheExactInstant() throws Exception {
        // The first call in the data starts at exactly 2026-09-01T00:39:12Z.
        assertEquals(5000, calls(json(dash("from", "2026-09-01T00:39:12Z"))));
        assertEquals(4999, calls(json(dash("from", "2026-09-01T00:39:13Z"))));
        assertEquals(0, calls(json(dash("to", "2026-09-01T00:39:12Z"))));
        assertEquals(1, calls(json(dash("to", "2026-09-01T00:39:13Z"))));
    }

    @Test
    void drillDownListsOnlyTheCampaignsTheFiltersSelect() throws Exception {
        JsonNode byCampaign = json(dash("campaign", "cmp_01"));
        assertEquals(1, byCampaign.get("channels").size());
        JsonNode rows = byCampaign.get("channels").get(0).get("campaigns");
        assertEquals(1, rows.size());
        assertEquals("cmp_01", rows.get(0).get("campaignId").asText());
        // A channel filter lists that channel's campaigns only: paid search has four, each with calls.
        JsonNode byChannel = json(dash("channel", "paid_search"));
        assertEquals(1, byChannel.get("channels").size());
        assertEquals(4 + 1, byChannel.get("channels").get(0).get("campaigns").size()); // four campaigns plus Unattributed
    }

    @Test
    void theControllerPassesTheRangeAndTheClockToTheVolumeSeries() throws Exception {
        // W60 ends 2026-10-31T00:00Z: that is still 10-30 in New York, so the zero-filled series has a 61st, empty day.
        JsonNode w60 = json(dash("granularity", "day", "from", "2026-09-01T00:00:00Z", "to", "2026-10-31T00:00:00Z"));
        JsonNode buckets = w60.get("timeseries").get("buckets");
        assertEquals(61, buckets.size());
        assertEquals("2026-10-30", buckets.get(60).get("start").asText());
        assertEquals(0, buckets.get(60).get("calls").asInt());
        // The partial rule uses the request's clock: the day containing asOf is still open in some office.
        JsonNode replay = json(dash("granularity", "day", "asOf", "2026-10-10T16:00:00Z"));
        for (JsonNode b : replay.get("timeseries").get("buckets")) {
            if (b.get("start").asText().equals("2026-10-10")) assertTrue(b.get("partial").asBoolean());
            if (b.get("start").asText().equals("2026-10-09")) assertEquals(false, b.get("partial").asBoolean());
        }
    }

    @Test
    void aBucketCutByTheSelectedRangeIsPartial() throws Exception {
        // Last 7 days at the end of the data (what the UI sends).
        JsonNode last7 = json(dash("granularity", "day", "from", "2026-10-23T02:22:51Z", "to", "2026-10-30T02:22:52Z"));
        JsonNode first = last7.get("timeseries").get("buckets").get(0);
        assertEquals("2026-10-22", first.get("start").asText());
        assertTrue(first.get("partial").asBoolean());
        JsonNode last = last7.get("timeseries").get("buckets").get(last7.get("timeseries").get("buckets").size() - 1);
        assertEquals("2026-10-29", last.get("start").asText());
        assertEquals(false, last.get("partial").asBoolean()); // the range ends just past the last call: not a cut
        // A custom Oct 1 to Oct 7 range ends at 00:00Z on Oct 8, inside the data, which cuts local Oct 7 in the west.
        JsonNode oct = json(dash("granularity", "day", "from", "2026-10-01T00:00:00Z", "to", "2026-10-08T00:00:00Z"));
        JsonNode lastOct = oct.get("timeseries").get("buckets").get(oct.get("timeseries").get("buckets").size() - 1);
        assertEquals("2026-10-07", lastOct.get("start").asText());
        assertTrue(lastOct.get("partial").asBoolean());
    }

    @Test
    void aWildDateRangeCannotBlowUpTheResponse() throws Exception {
        for (String g : new String[] {"hour", "day"}) {
            JsonNode d = json(dash("granularity", g, "from", "1900-01-01T00:00:00Z", "to", "2200-01-01T00:00:00Z"));
            assertEquals(5000, calls(d));
            assertTrue(d.get("timeseries").get("buckets").size() < 2000, g);
        }
    }

    @Test
    void instantsOutsideTheSupportedYearsAreA400NotA500() throws Exception {
        for (String p : new String[] {"asOf", "from", "to"}) {
            for (String v : new String[] {"0001-01-01T00:00:00Z", "9999-12-31T23:59:59Z", "-999999999-01-01T00:00:00Z"}) {
                mvc.perform(dash(p, v)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").isNotEmpty());
            }
        }
        mvc.perform(dash("asOf", "1999-12-31T23:59:59Z")).andExpect(status().isOk()); // before the data is still fine
    }

    @Test
    void aChannelWithNoMatchingCallsIsStillListedAsAZeroRow() throws Exception {
        JsonNode d = json(dash("outcome", "pending"));
        assertEquals(6, d.get("channels").size());
        JsonNode display = null;
        for (JsonNode ch : d.get("channels")) if (ch.get("channel").asText().equals("display")) display = ch;
        assertEquals(0, display.get("calls").asInt());
        assertTrue(display.get("bookedRate").isNull() && display.get("qualifiedOrBetterRate").isNull());
        assertEquals(false, display.get("campaigns").isEmpty());
        JsonNode one = json(dash("campaign", "cmp_07", "outcome", "pending"));
        assertEquals(0, calls(one));
        assertEquals(1, one.get("channels").size());
        assertEquals("cmp_07", one.get("channels").get(0).get("campaigns").get(0).get("campaignId").asText());
    }

    @Test
    void equalFromAndToIsAnEmptyRangeNotAnError() throws Exception {
        assertEquals(0, calls(json(dash("from", "2026-10-01T00:00:00Z", "to", "2026-10-01T00:00:00Z"))));
    }
}
