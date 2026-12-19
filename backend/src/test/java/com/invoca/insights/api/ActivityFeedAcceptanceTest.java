package com.invoca.insights.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.invoca.insights.store.CallFilter;
import com.invoca.insights.store.CallStateRepository;
import com.invoca.insights.store.FeedEvent;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The activity feed on the real CSVs: events, order, the c_000021 anchor, the 311 count, filters and the ordering rule. */
@SpringBootTest
@AutoConfigureMockMvc
class ActivityFeedAcceptanceTest {

    private static final Instant FINAL = Instant.parse("2026-11-01T13:33:15Z");
    private static final List<String> OUTCOMES = List.of("booked", "qualified_lead", "not_qualified", "missed", "voicemail", "pending");

    @Autowired MockMvc mvc;
    @Autowired CallStateRepository repo;

    private static MockHttpServletRequestBuilder dash(String... kv) {
        MockHttpServletRequestBuilder b = get("/api/dashboard");
        for (int i = 0; i < kv.length; i += 2) b.param(kv[i], kv[i + 1]);
        return b;
    }

    private JsonNode json(MockHttpServletRequestBuilder req) throws Exception {
        return new ObjectMapper().readTree(mvc.perform(req).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode feed(String... kv) throws Exception {
        return json(dash(kv)).get("feed");
    }

    private static JsonNode firstOfType(JsonNode feed, String type) {
        for (JsonNode r : feed) if (r.get("type").asText().equals(type)) return r;
        return null;
    }

    @Test
    void ac_07_1_fieldsAndOrder() throws Exception {
        JsonNode feed = feed();
        assertEquals(50, feed.size()); // the default limit
        Instant prevTime = null;
        String prevCall = null;
        for (JsonNode r : feed) {
            for (String f : List.of("type", "eventTime", "callId", "startedAt", "durationSeconds", "locationId", "officeName",
                    "timezone", "channel", "campaignId", "campaignName", "outcome", "revenueUsd")) {
                assertTrue(r.has(f), "missing " + f);
            }
            assertTrue(r.get("type").asText().equals("call_received") || r.get("type").asText().equals("outcome_resolved"));
            assertTrue(OUTCOMES.contains(r.get("outcome").asText()));
            assertNotNull(r.get("officeName").asText());
            assertTrue(r.get("timezone").asText().startsWith("America/"));
            assertEquals(r.get("campaignId").isNull(), r.get("campaignName").isNull());
            if (r.get("type").asText().equals("call_received")) assertTrue(r.get("durationSeconds").asInt() > 0);
            Instant t = Instant.parse(r.get("eventTime").asText());
            String call = r.get("callId").asText();
            if (prevTime != null) {
                assertTrue(!t.isAfter(prevTime), "newest first");
                if (t.equals(prevTime)) assertTrue(call.compareTo(prevCall) <= 0, "ties by call id, descending");
            }
            prevTime = t;
            prevCall = call;
        }
    }

    @Test
    void ac_07_2_c000021ResolvesAt185534() throws Exception {
        JsonNode after = feed("asOf", "2026-10-10T18:56:00Z", "feedLimit", "200");
        JsonNode resolved = firstOfType(after, "outcome_resolved");
        assertEquals("c_000021", resolved.get("callId").asText());
        assertEquals("booked", resolved.get("outcome").asText());
        assertEquals(0, new java.math.BigDecimal("179.00").compareTo(resolved.get("revenueUsd").decimalValue()));
        assertEquals("2026-10-10T18:55:34Z", resolved.get("eventTime").asText());
        // The rest of the row: the call's own details, from the raw data.
        assertEquals("2026-10-07T22:16:52Z", resolved.get("startedAt").asText());
        assertEquals(389, resolved.get("durationSeconds").asInt());
        assertEquals("loc_03", resolved.get("locationId").asText());
        assertEquals("Lakeview Office", resolved.get("officeName").asText());
        assertEquals("America/Chicago", resolved.get("timezone").asText());
        assertEquals("direct", resolved.get("channel").asText());
        assertEquals("cmp_09", resolved.get("campaignId").asText());
        assertEquals("Direct - Listed Number", resolved.get("campaignName").asText());

        JsonNode before = feed("asOf", "2026-10-10T18:55:00Z", "feedLimit", "200");
        for (JsonNode r : before) {
            assertFalse(r.get("type").asText().equals("outcome_resolved") && r.get("callId").asText().equals("c_000021"));
        }
        // The call itself is still pending at that instant, and its call-received row says so.
        boolean seen = false;
        for (JsonNode r : feed("asOf", "2026-10-10T18:55:00Z", "feedLimit", "200", "outcome", "pending", "from", "2026-10-07T00:00:00Z", "to", "2026-10-08T00:00:00Z")) {
            if (r.get("callId").asText().equals("c_000021")) {
                assertEquals("call_received", r.get("type").asText());
                assertEquals("pending", r.get("outcome").asText());
                assertTrue(r.get("revenueUsd").isNull());
                seen = true;
            }
        }
        assertTrue(seen, "c_000021 is pending and in range at 18:55:00");
    }

    @Test
    void ac_07_3_311ResolvedEvents() {
        List<FeedEvent> all = repo.feed(FINAL, CallFilter.NONE, 100_000);
        long received = all.stream().filter(e -> e.type().equals("call_received")).count();
        Set<String> resolvedCalls = new HashSet<>();
        long resolved = 0;
        for (FeedEvent e : all) {
            if (e.type().equals("outcome_resolved")) {
                resolved++;
                resolvedCalls.add(e.callId());
            }
        }
        assertEquals(5000, received);
        assertEquals(311, resolved);
        assertEquals(311, resolvedCalls.size(), "a call that resolves produces exactly one such event");
    }

    @Test
    void ac_07_4_feedObeysFilters() throws Exception {
        String[][] combos = {
            {"channel", "paid_search", "outcome", "booked"},
            {"campaign", "unattributed"},
            {"outcome", "pending"},
            {"from", "2026-10-01T00:00:00Z", "to", "2026-10-08T00:00:00Z", "channel", "social"},
            {"channel", "paid_search", "campaign", "cmp_08"},
        };
        for (String[] kv : combos) {
            String[] args = java.util.Arrays.copyOf(kv, kv.length + 2);
            args[kv.length] = "feedLimit";
            args[kv.length + 1] = "200";
            Set<String> inScope = new HashSet<>();
            repo.currentState(FINAL, filterOf(kv)).forEach(c -> inScope.add(c.callId()));
            for (JsonNode r : feed(args)) {
                assertTrue(inScope.contains(r.get("callId").asText()), String.join(",", kv) + " leaked " + r.get("callId").asText());
            }
            // Every in-scope call has its call-received event, so the feed is exactly the filtered calls' events.
            long received = repo.feed(FINAL, filterOf(kv), 100_000).stream().filter(e -> e.type().equals("call_received")).count();
            assertEquals(inScope.size(), received, String.join(",", kv));
        }
    }

    private static CallFilter filterOf(String[] kv) {
        Instant from = null, to = null;
        java.util.List<String> channels = new java.util.ArrayList<>(), campaigns = new java.util.ArrayList<>(), outcomes = new java.util.ArrayList<>();
        for (int i = 0; i < kv.length; i += 2) {
            switch (kv[i]) {
                case "from" -> from = Instant.parse(kv[i + 1]);
                case "to" -> to = Instant.parse(kv[i + 1]);
                case "channel" -> channels.add(kv[i + 1]);
                case "campaign" -> campaigns.add(kv[i + 1]);
                case "outcome" -> outcomes.add(kv[i + 1]);
                default -> throw new IllegalArgumentException(kv[i]);
            }
        }
        return new CallFilter(from, to, channels, campaigns, outcomes);
    }

    /** Every event newly visible at the next instant is at least as new as every event already visible. */
    private void assertNewEventsNeverBelowOldOnes(CallFilter filter) {
        Set<String> seen = new HashSet<>();
        Instant newest = null;
        int steps = 0;
        Instant end = repo.maxUpdatedAt();
        for (Instant t = repo.minUpdatedAt(); ; t = t.plusSeconds(6 * 3600)) {
            Instant at = t.isAfter(end) ? end : t;
            List<FeedEvent> events = repo.feed(at, filter, 100_000);
            for (FeedEvent e : events) {
                String key = e.callId() + "/" + e.type();
                if (!seen.contains(key) && newest != null) {
                    assertFalse(e.eventTime().isBefore(newest), "new event " + key + " below older ones at " + at);
                }
            }
            for (FeedEvent e : events) {
                seen.add(e.callId() + "/" + e.type());
                if (newest == null || e.eventTime().isAfter(newest)) newest = e.eventTime();
            }
            steps++;
            if (at.equals(end)) break;
        }
        assertTrue(steps >= 248);
    }

    @Test
    void ac_07_5_newEventsNeverBelowOldOnes_noFilter() {
        assertNewEventsNeverBelowOldOnes(CallFilter.NONE);
    }

    @Test
    void ac_07_5_newEventsNeverBelowOldOnes_channelFilter() {
        assertNewEventsNeverBelowOldOnes(new CallFilter(null, null, List.of("paid_search"), List.of(), List.of()));
    }

    @Test
    void outcomeFilterMayInsertOlderCallReceived() throws Exception {
        // With outcome=booked, c_000021 does not match while it is pending. When it resolves, its older "Call received"
        // row appears too, below the newer "Outcome resolved" row: the one documented exception to newest-on-top.
        JsonNode before = feed("outcome", "booked", "asOf", "2026-10-10T18:55:00Z", "feedLimit", "200");
        for (JsonNode r : before) assertFalse(r.get("callId").asText().equals("c_000021"));
        JsonNode after = feed("outcome", "booked", "asOf", "2026-10-10T18:56:00Z", "feedLimit", "200");
        int resolvedAt = -1, receivedAt = -1;
        for (int i = 0; i < after.size(); i++) {
            JsonNode r = after.get(i);
            if (!r.get("callId").asText().equals("c_000021")) continue;
            if (r.get("type").asText().equals("outcome_resolved")) resolvedAt = i;
            else receivedAt = i;
        }
        assertTrue(resolvedAt >= 0 && receivedAt >= 0);
        assertTrue(receivedAt > resolvedAt, "the call-received row slots in below the newer resolved row");
        assertEquals(0, resolvedAt, "the Outcome resolved row still lands on top");
    }

    @Test
    void eventsThatShareATimeAreOrderedByCallIdDescendingOnRealData() throws Exception {
        // 8 pairs of call-received events share a time in the data, e.g. these two at 2026-09-02T20:02:55Z.
        JsonNode feed = feed("asOf", "2026-09-02T20:02:55Z", "feedLimit", "200");
        int a = -1, b = -1;
        for (int i = 0; i < feed.size(); i++) {
            if (feed.get(i).get("callId").asText().equals("c_003883")) a = i;
            if (feed.get(i).get("callId").asText().equals("c_002300")) b = i;
        }
        assertTrue(a >= 0 && b >= 0);
        assertEquals(feed.get(a).get("eventTime").asText(), feed.get(b).get("eventTime").asText());
        assertEquals(b, a + 1, "adjacent, higher call id first");
    }

    @Test
    void outcomePendingFilterDropsACallsRowsOnceItResolves() throws Exception {
        // The consequence of filtering on the call's current state: with outcome=pending, c_000021's row is there while it is
        // pending and gone when it resolves (and no Outcome resolved row ever appears under that filter).
        String[] window = {"outcome", "pending", "from", "2026-10-07T00:00:00Z", "to", "2026-10-08T00:00:00Z", "feedLimit", "200"};
        boolean before = false, after = false;
        for (JsonNode r : feed(concat(window, "asOf", "2026-10-10T18:55:00Z"))) before |= r.get("callId").asText().equals("c_000021");
        for (JsonNode r : feed(concat(window, "asOf", "2026-10-10T18:56:00Z"))) after |= r.get("callId").asText().equals("c_000021");
        assertTrue(before);
        assertFalse(after);
        for (JsonNode r : feed(concat(window, "asOf", "2026-10-30T00:00:00Z"))) assertEquals("call_received", r.get("type").asText());
    }

    private static String[] concat(String[] a, String... b) {
        String[] out = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    @Test
    void feedLimitDefaultsTo50AndIsBoundedTo1Through200() throws Exception {
        assertEquals(50, feed().size());
        assertEquals(7, feed("feedLimit", "7").size());
        assertEquals(200, feed("feedLimit", "200").size());
        for (String bad : new String[] {"0", "201", "-1", "many"}) {
            mvc.perform(dash("feedLimit", bad)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").isNotEmpty());
        }
    }

    @Test
    void noEventsExistBeforeTheFirstVersionOrForAnEmptyResult() throws Exception {
        assertEquals(0, feed("asOf", "2026-09-01T00:39:36Z").size());
        assertEquals(0, feed("channel", "paid_search", "campaign", "cmp_08").size());
    }

    @Test
    void theFeedOfAClockInstantNeverShowsLaterEvents() throws Exception {
        Instant asOf = Instant.parse("2026-10-08T00:00:00Z");
        for (JsonNode r : feed("asOf", asOf.toString(), "feedLimit", "200")) {
            assertFalse(Instant.parse(r.get("eventTime").asText()).isAfter(asOf));
        }
    }

    @Test
    void aCallsRowsShowItsCurrentStateNotTheStateAtTheEvent() throws Exception {
        // Once c_000021 has resolved (asOf Oct 11), its older "Call received" row already says booked ($179): rows show the
        // call's current state, not its state when the event happened.
        Map<String, JsonNode> rows = new HashMap<>();
        for (JsonNode r : feed("asOf", "2026-10-11T00:00:00Z", "feedLimit", "200", "from", "2026-10-07T00:00:00Z", "to", "2026-10-08T00:00:00Z")) {
            if (r.get("callId").asText().equals("c_000021")) rows.put(r.get("type").asText(), r);
        }
        assertEquals(2, rows.size(), "both of c_000021's rows are in this window");
        for (JsonNode r : rows.values()) {
            assertEquals("booked", r.get("outcome").asText());
            assertEquals(0, new java.math.BigDecimal("179.00").compareTo(r.get("revenueUsd").decimalValue()));
        }
    }
}
