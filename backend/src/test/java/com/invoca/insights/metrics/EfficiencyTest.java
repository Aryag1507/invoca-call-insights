package com.invoca.insights.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Spend, cost per booking and ROAS on hand-built calls: the window rule, rounding and every n/a case. */
class EfficiencyTest {

    private static final long DAY = 86_400L;
    private static final Instant T0 = Instant.parse("2026-09-01T12:00:00Z");

    private static Metrics.CampaignInfo camp(String id, String channel, String budget) {
        return new Metrics.CampaignInfo(id, id.toUpperCase(), channel, new BigDecimal(budget));
    }

    private static CallState call(String id, String campaign, String channel, String outcome, String revenue) {
        return new CallState(id, campaign, channel, true, outcome, revenue == null ? null : new BigDecimal(revenue), T0, "loc_01");
    }

    private static Metrics.ChannelRow channel(List<CallState> calls, List<Metrics.CampaignInfo> camps, long seconds, String name) {
        return Metrics.byChannel(calls, camps, seconds).stream().filter(c -> c.channel().equals(name)).findFirst().orElseThrow();
    }

    private static Metrics.CampaignRow row(Metrics.ChannelRow ch, String id) {
        return ch.campaigns().stream().filter(r -> id.equals(r.campaignId())).findFirst().orElseThrow();
    }

    private static void assertMoney(String expected, BigDecimal actual) {
        assertEquals(new BigDecimal(expected), actual, "expected " + expected + " but was " + actual);
    }

    // ---- the spend window: [from ?? dataStart, min(to ?? asOf, asOf)], clamped at zero

    @Test
    void spendWindowIsFromToClampedToTheClock() {
        Instant dataStart = Instant.parse("2026-09-01T00:39:12Z");
        Instant asOf = Instant.parse("2026-11-01T13:33:15Z");
        Instant from = Instant.parse("2026-10-01T00:00:00Z");
        Instant to = Instant.parse("2026-10-08T00:00:00Z");
        assertEquals(7 * DAY, Metrics.spendWindowSeconds(from, to, dataStart, asOf));
        assertEquals(asOf.getEpochSecond() - dataStart.getEpochSecond(), Metrics.spendWindowSeconds(null, null, dataStart, asOf), "open range: data start to the clock");
        assertEquals(asOf.getEpochSecond() - from.getEpochSecond(), Metrics.spendWindowSeconds(from, Instant.parse("2030-01-01T00:00:00Z"), dataStart, asOf), "the end is capped at the clock");
        assertEquals(to.getEpochSecond() - dataStart.getEpochSecond(), Metrics.spendWindowSeconds(null, to, dataStart, asOf), "open start: from the data start");
    }

    @Test
    void asOfBeforeFromGivesNa() {
        Instant from = Instant.parse("2026-10-01T00:00:00Z");
        Instant asOf = Instant.parse("2026-09-15T00:00:00Z");
        long seconds = Metrics.spendWindowSeconds(from, null, Instant.parse("2026-09-01T00:39:12Z"), asOf);
        assertEquals(0, seconds);
        Metrics.ChannelRow ch = channel(List.of(call("1", "a", "paid_search", "booked", "100.00")), List.of(camp("a", "paid_search", "100.00")), seconds, "paid_search");
        assertMoney("0.00", ch.spend());
        assertNull(ch.costPerBooking());
        assertNull(ch.roas());
    }

    // ---- spend

    @Test
    void spendIsTheDailyBudgetTimesTheDaysInTheWindow() {
        List<CallState> calls = List.of(call("1", "a", "paid_search", "booked", "100.00"));
        assertMoney("50.00", row(channel(calls, List.of(camp("a", "paid_search", "100.00")), DAY / 2, "paid_search"), "a").spend());
        assertMoney("1500.00", row(channel(calls, List.of(camp("a", "paid_search", "50.00")), 30 * DAY, "paid_search"), "a").spend());
    }

    @Test
    void spendScalesWithTheWindow() {
        List<CallState> calls = List.of(call("1", "a", "paid_search", "booked", "100.00"));
        List<Metrics.CampaignInfo> camps = List.of(camp("a", "paid_search", "40.00"));
        BigDecimal d30 = row(channel(calls, camps, 30 * DAY, "paid_search"), "a").spend();
        BigDecimal d60 = row(channel(calls, camps, 60 * DAY, "paid_search"), "a").spend();
        assertMoney("1200.00", d30);
        assertMoney("2400.00", d60);
        assertEquals(0, d60.compareTo(d30.multiply(new BigDecimal(2))));
    }

    @Test
    void channelSpendIsTheSumOfItsCampaignsIncludingOnesWithNoCalls() {
        List<CallState> calls = List.of(call("1", "a", "paid_search", "booked", "100.00"));
        List<Metrics.CampaignInfo> camps = List.of(camp("a", "paid_search", "100.00"), camp("idle", "paid_search", "60.00"));
        Metrics.ChannelRow ch = channel(calls, camps, 10 * DAY, "paid_search");
        assertMoney("1000.00", row(ch, "a").spend());
        assertMoney("600.00", row(ch, "idle").spend());
        assertMoney("1600.00", ch.spend());
    }

    @Test
    void aCampaignWithNoCallsStillShowsItsSpendButNoCostPerBooking() {
        Metrics.ChannelRow ch = channel(List.of(call("1", "a", "display", "booked", "100.00")),
                List.of(camp("a", "display", "100.00"), camp("retargeting", "display", "60.00")), 7 * DAY, "display");
        Metrics.CampaignRow idle = row(ch, "retargeting");
        assertEquals(0, idle.calls());
        assertMoney("420.00", idle.spend()); // "$420 spent, 0 calls"
        assertNull(idle.costPerBooking());
        assertEquals(0.0, idle.roas());      // spent and earned nothing back
    }

    // ---- cost per booking and ROAS

    @Test
    void costPerBookingIsSpendOverBookingsAndRoasIsRevenueOverSpend() {
        List<CallState> calls = List.of(call("1", "a", "social", "booked", "300.00"), call("2", "a", "social", "booked", "200.00"),
                call("3", "a", "social", "missed", null));
        Metrics.CampaignRow a = row(channel(calls, List.of(camp("a", "social", "100.00")), 5 * DAY, "social"), "a");
        assertMoney("500.00", a.spend());
        assertMoney("250.00", a.costPerBooking()); // 500 spend / 2 bookings
        assertEquals(1.0, a.roas(), 1e-12);         // 500 revenue / 500 spend
    }

    @Test
    void costPerBookingIsRoundedHalfUpToTheCentFromTheUnroundedSpend() {
        // $1 a day for 3 hours is $0.125; one booking: HALF_UP gives $0.13 (HALF_EVEN would give $0.12).
        List<CallState> calls = List.of(call("1", "a", "social", "booked", "10.00"));
        Metrics.CampaignRow a = row(channel(calls, List.of(camp("a", "social", "1.00")), 3 * 3600, "social"), "a");
        assertMoney("0.13", a.costPerBooking());
        // $100 over 3 bookings: 33.333... rounds to 33.33
        List<CallState> three = List.of(call("1", "a", "social", "booked", "10.00"), call("2", "a", "social", "booked", "10.00"), call("3", "a", "social", "booked", "10.00"));
        assertMoney("33.33", row(channel(three, List.of(camp("a", "social", "100.00")), DAY, "social"), "a").costPerBooking());
    }

    @Test
    void zeroBudgetIsNaEvenWithBookings() {
        Metrics.ChannelRow ch = channel(List.of(call("1", "o", "organic", "booked", "100.00")), List.of(camp("o", "organic", "0.00")), 60 * DAY, "organic");
        assertMoney("0.00", ch.spend());
        assertNull(ch.costPerBooking());
        assertNull(ch.roas());
        assertNull(row(ch, "o").costPerBooking());
        assertNull(row(ch, "o").roas());
    }

    @Test
    void zeroBookingsIsNaButTheSpendStillShows() {
        Metrics.ChannelRow ch = channel(List.of(call("1", "a", "social", "missed", null), call("2", "a", "social", null, null)),
                List.of(camp("a", "social", "100.00")), 2 * DAY, "social");
        assertMoney("200.00", ch.spend());
        assertNull(ch.costPerBooking());   // no bookings to divide by
        assertEquals(0.0, ch.roas());      // spent money and earned nothing: a result, not n/a
    }

    @Test
    void roasIsZeroWhenThereIsSpendAndNoRevenueButNaWhenThereIsNoSpend() {
        List<CallState> calls = List.of(call("1", "a", "social", "missed", null));
        Metrics.CampaignRow spent = row(channel(calls, List.of(camp("a", "social", "10.00")), DAY, "social"), "a");
        assertMoney("10.00", spent.spend());
        assertEquals(0.0, spent.roas());
        assertNull(spent.costPerBooking());
        Metrics.CampaignRow free = row(channel(calls, List.of(camp("a", "social", "0.00")), DAY, "social"), "a");
        assertNull(free.roas());           // no spend: cannot divide
        assertNull(free.costPerBooking());
    }

    // ---- unattributed calls

    @Test
    void unattributedCallsAddToNeitherSpendNorBookings() {
        List<CallState> calls = List.of(call("1", "a", "social", "booked", "100.00"),
                call("2", null, "social", "booked", "400.00"), call("3", null, "social", "booked", "400.00"));
        Metrics.ChannelRow ch = channel(calls, List.of(camp("a", "social", "100.00")), 2 * DAY, "social");
        // Channel totals (REQ-02) still include the unattributed calls ...
        assertEquals(3, ch.calls());
        assertMoney("900.00", ch.bookedRevenue());
        // ... but efficiency uses attributed bookings and revenue only: 200 spend / 1 booking, 100 revenue / 200 spend.
        assertMoney("200.00", ch.spend());
        assertMoney("200.00", ch.costPerBooking());
        assertEquals(0.5, ch.roas(), 1e-12);
        Metrics.CampaignRow un = ch.campaigns().stream().filter(r -> r.campaignId() == null).findFirst().orElseThrow();
        assertMoney("0.00", un.spend());
        assertNull(un.costPerBooking());
        assertNull(un.roas());
    }

    @Test
    void aChannelWithOnlyUnattributedBookingsHasNoCostPerBooking() {
        Metrics.ChannelRow ch = channel(List.of(call("1", null, "social", "booked", "400.00")), List.of(camp("a", "social", "100.00")), DAY, "social");
        assertMoney("100.00", ch.spend());
        assertNull(ch.costPerBooking());   // no attributed bookings
        assertEquals(0.0, ch.roas());      // and no attributed revenue: 0.00x
    }
}
