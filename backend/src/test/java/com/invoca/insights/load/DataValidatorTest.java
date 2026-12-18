package com.invoca.insights.load;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** AC-12.1 and AC-12.3: every check passes on clean input and fails on deliberately corrupted input. */
class DataValidatorTest {

    private static final Map<String, String> CAMPAIGNS = Map.of("cmp_01", "paid_search", "cmp_02", "organic");
    private static final Set<String> LOCATIONS = Set.of("loc_01", "loc_02");
    private static final Instant T0 = Instant.parse("2026-09-01T10:00:00Z");

    /** Mutable builder for a valid row; tests corrupt one field at a time. */
    private static final class B {
        int seq = 1;
        String callId = "c_1";
        Instant started = T0;
        Instant ended = T0.plusSeconds(60);
        int duration = 60;
        String callerHash = "h_1";
        String tracking = "+1-555-0100";
        String campaign = "cmp_01";
        String channel = "paid_search";
        String location = "loc_01";
        boolean answered = true;
        String outcome = "booked";
        BigDecimal revenue = new BigDecimal("100.00");
        String agent = "agt_1";
        Instant updated = T0.plusSeconds(70);

        B set(Consumer<B> change) { change.accept(this); return this; }
        B call(String v) { callId = v; return this; }
        B seq(int v) { seq = v; return this; }
        B tracking(String v) { tracking = v; return this; }
        B campaign(String v) { campaign = v; return this; }
        B channel(String v) { channel = v; return this; }
        B location(String v) { location = v; return this; }
        B answered(boolean v) { answered = v; return this; }
        B outcome(String v) { outcome = v; return this; }
        B revenue(String v) { revenue = v == null ? null : new BigDecimal(v); return this; }
        B agent(String v) { agent = v; return this; }
        B duration(int v) { duration = v; return this; }
        B updated(String iso) { updated = Instant.parse(iso); return this; }

        CallVersionRow build() {
            return new CallVersionRow(seq, callId, started, ended, duration, callerHash, tracking, campaign, channel,
                    location, answered, outcome, revenue, agent, updated);
        }
    }

    private static Map<String, Integer> validate(B... rows) {
        List<CallVersionRow> list = new ArrayList<>();
        for (B b : rows) list.add(b.build());
        return DataValidator.validate(list, CAMPAIGNS, LOCATIONS);
    }

    /** The named check reports `expected` violations and every other check stays at zero. */
    private static void assertOnly(String check, int expected, Map<String, Integer> result) {
        result.forEach((name, n) -> assertEquals(name.equals(check) ? expected : 0, n, name + " in " + result));
    }

    /** A call first pending, then resolved with revenue. */
    private static B[] pendingThenBooked() {
        return new B[] {
            new B().outcome(null).revenue(null).updated("2026-09-01T10:01:10Z"),
            new B().seq(2).updated("2026-09-03T10:00:00Z")
        };
    }

    @Test
    void cleanDataHasZeroViolationsAndEveryCheckIsReported() {
        Map<String, Integer> r = validate(pendingThenBooked());
        assertEquals(DataValidator.CHECKS, List.copyOf(r.keySet()));
        assertOnly("none", 0, r);
    }

    private static final String LATER = "2026-09-02T10:00:00Z";

    @Test
    void everyFixedFieldChangingAcrossVersionsFails() {
        // Each of the ten fields in PLAN section 2, corrupted on its own in the later version.
        Map<String, Consumer<B>> corruptions = new java.util.LinkedHashMap<>();
        corruptions.put("started_at", b -> b.started = T0.plusSeconds(5));
        corruptions.put("ended_at", b -> b.ended = T0.plusSeconds(90));
        corruptions.put("duration_seconds", b -> b.duration = 99);
        corruptions.put("caller_number_hash", b -> b.callerHash = "h_other");
        corruptions.put("tracking_number", b -> b.tracking = "+1-555-0199");
        corruptions.put("campaign_id", b -> b.campaign = "cmp_02");
        corruptions.put("marketing_channel", b -> b.channel = "organic");
        corruptions.put("location_id", b -> b.location = "loc_02");
        corruptions.put("answered", b -> b.answered = false);
        corruptions.put("agent_id", b -> b.agent = "agt_2");
        assertEquals(10, corruptions.size());
        corruptions.forEach((field, corrupt) -> {
            Map<String, Integer> r = validate(new B(), new B().seq(2).updated(LATER).set(corrupt));
            assertEquals(1, r.get("fixed_fields"), field + " change should be reported once: " + r);
        });
    }

    @Test
    void outcomeBecomingEmptyFails() {
        assertOnly("no_regression", 1, validate(
                new B().outcome("qualified_lead").revenue(null),
                new B().seq(2).outcome(null).revenue(null).updated(LATER)));
    }

    @Test
    void resolvedOutcomeChangingFails() {
        assertOnly("no_regression", 1, validate(
                new B().outcome("qualified_lead").revenue(null),
                new B().seq(2).outcome("not_qualified").revenue(null).updated(LATER)));
    }

    @Test
    void revenueDisappearingFails() {
        assertOnly("no_regression", 1, validate(new B(), new B().seq(2).revenue(null).updated(LATER)));
    }

    @Test
    void revenueAmountChangingFails() {
        assertOnly("no_regression", 1, validate(new B(), new B().seq(2).revenue("120.00").updated(LATER)));
    }

    @Test
    void sameRevenueWrittenWithDifferentScaleIsNotARegression() {
        assertOnly("no_regression", 0, validate(new B(), new B().seq(2).revenue("100.0").updated(LATER)));
    }

    @Test
    void regressionIsJudgedInUpdatedAtOrderNotFileOrder() {
        // File order is resolved-then-pending, but updated_at says pending came first: that is valid (F5).
        assertOnly("no_regression", 0, validate(new B().updated("2026-09-03T10:00:00Z"),
                new B().seq(2).outcome(null).revenue(null).updated("2026-09-01T10:01:10Z")));
    }

    @Test
    void answeredFalseWithNonMissedOutcomeFails() {
        assertOnly("answered_false_outcome", 1, validate(new B().answered(false).agent(null).outcome("booked")));
    }

    @Test
    void answeredFalseWithEmptyOutcomeFails() {
        assertOnly("answered_false_outcome", 1, validate(new B().answered(false).agent(null).outcome(null).revenue(null)));
    }

    @Test
    void answeredFalseWithMissedOrVoicemailPasses() {
        assertOnly("answered_false_outcome", 0, validate(
                new B().answered(false).agent(null).outcome("missed").revenue(null),
                new B().call("c_2").seq(2).answered(false).agent(null).outcome("voicemail").revenue(null)));
    }

    @Test
    void answeredTrueWithoutAgentFails() {
        assertOnly("answered_true_agent", 1, validate(new B().agent(null)));
    }

    @Test
    void revenueOnNonBookedFails() {
        assertOnly("revenue_only_booked", 1, validate(new B().outcome("qualified_lead").revenue("50.00")));
    }

    @Test
    void durationTooLargeOrTooSmallFails() {
        assertOnly("duration_matches", 1, validate(new B().duration(61)));
        assertOnly("duration_matches", 1, validate(new B().duration(59)));
    }

    @Test
    void unknownCampaignFails() {
        assertOnly("campaign_resolves", 1, validate(new B().campaign("cmp_99")));
    }

    @Test
    void unknownLocationFails() {
        assertOnly("location_resolves", 1, validate(new B().location("loc_99")));
    }

    @Test
    void channelDifferentFromCampaignChannelFails() {
        assertOnly("channel_matches_campaign", 1, validate(new B().channel("social")));
    }

    @Test
    void emptyCampaignIsAllowed() {
        Map<String, Integer> r = validate(new B().campaign(null));
        assertEquals(0, r.get("campaign_resolves"));
        assertEquals(0, r.get("channel_matches_campaign"));
    }
}
