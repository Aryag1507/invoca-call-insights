package com.invoca.insights.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Hand-built fixtures for the rate and drill-down rules. */
class MetricsTest {

    private static final List<Metrics.CampaignInfo> CAMPAIGNS = List.of(
            new Metrics.CampaignInfo("cmp_a", "Alpha", "paid_search", java.math.BigDecimal.ZERO),
            new Metrics.CampaignInfo("cmp_b", "Beta", "paid_search", java.math.BigDecimal.ZERO),
            new Metrics.CampaignInfo("cmp_c", "Gamma", "social", java.math.BigDecimal.ZERO));

    private static CallState call(String id, String campaign, String channel, String outcome, String revenue) {
        return new CallState(id, campaign, channel, outcome != null && !outcome.equals("missed"), outcome,
                revenue == null ? null : new BigDecimal(revenue), Instant.parse("2026-09-01T12:00:00Z"), "loc_01");
    }

    @Test
    void pendingInDenominatorNeverNumerator() {
        // 1 booked, 1 qualified, 2 pending: rate = 2/4, not 2/2.
        List<CallState> calls = List.of(
                call("1", "cmp_a", "paid_search", "booked", "100.00"),
                call("2", "cmp_a", "paid_search", "qualified_lead", null),
                call("3", "cmp_a", "paid_search", null, null),
                call("4", "cmp_a", "paid_search", null, null));
        Metrics.ChannelRow ch = Metrics.byChannel(calls, CAMPAIGNS, 0).get(0);
        assertEquals(4, ch.calls());
        assertEquals(0.5, ch.qualifiedOrBetterRate());
        assertEquals(0.25, ch.bookedRate());
        assertEquals(0.5, Metrics.kpis(calls).qualifiedOrBetterRate());
    }

    @Test
    void allPendingGivesZeroNotNullRateWhenThereAreCalls() {
        List<CallState> calls = List.of(call("1", "cmp_a", "paid_search", null, null));
        Metrics.ChannelRow ch = Metrics.byChannel(calls, CAMPAIGNS, 0).get(0);
        assertEquals(0.0, ch.qualifiedOrBetterRate());
        assertEquals(0.0, ch.bookedRate());
    }

    @Test
    void campaignRowsSumToChannelAndUnattributedHasItsOwnRow() {
        List<CallState> calls = List.of(
                call("1", "cmp_a", "paid_search", "booked", "100.00"),
                call("2", "cmp_b", "paid_search", "missed", null),
                call("3", null, "paid_search", "booked", "50.00"),
                call("4", null, "paid_search", "voicemail", null));
        Metrics.ChannelRow ch = Metrics.byChannel(calls, CAMPAIGNS, 0).get(0);
        assertEquals(4, ch.calls());
        assertEquals(4, ch.campaigns().stream().mapToInt(Metrics.CampaignRow::calls).sum());
        Metrics.CampaignRow un = ch.campaigns().stream().filter(r -> r.campaignId() == null).findFirst().orElseThrow();
        assertEquals("Unattributed", un.name());
        assertEquals(2, un.calls());
        assertEquals(0, new BigDecimal("50.00").compareTo(un.bookedRevenue()));
        assertEquals(0, new BigDecimal("150.00").compareTo(ch.bookedRevenue()));
    }

    @Test
    void noUnattributedRowWhenThereAreNoUnattributedCalls() {
        List<CallState> calls = List.of(call("1", "cmp_a", "paid_search", "booked", "100.00"));
        Metrics.ChannelRow ch = Metrics.byChannel(calls, CAMPAIGNS, 0).get(0);
        assertEquals(false, ch.campaigns().stream().anyMatch(r -> r.campaignId() == null));
    }

    @Test
    void campaignsWithNoCallsStillGetAZeroRowWithNullRates() {
        List<CallState> calls = List.of(call("1", "cmp_a", "paid_search", "booked", "100.00"));
        Metrics.ChannelRow ch = Metrics.byChannel(calls, CAMPAIGNS, 0).get(0);
        Metrics.CampaignRow beta = ch.campaigns().stream().filter(r -> "cmp_b".equals(r.campaignId())).findFirst().orElseThrow();
        assertEquals(0, beta.calls());
        assertNull(beta.bookedRate());
        assertNull(beta.qualifiedOrBetterRate());
        assertEquals(6, beta.outcomes().size());
    }

    @Test
    void aChannelWithNoCallsIsStillListedAsAZeroRowWhenItsCampaignsAreInScope() {
        List<CallState> calls = List.of(call("1", "cmp_a", "paid_search", "booked", "100.00"));
        List<Metrics.ChannelRow> rows = Metrics.byChannel(calls, CAMPAIGNS, 0);
        assertEquals(List.of("paid_search", "social"), rows.stream().map(Metrics.ChannelRow::channel).toList());
        Metrics.ChannelRow social = rows.get(1);
        assertEquals(0, social.calls());
        assertNull(social.bookedRate());
        assertNull(social.qualifiedOrBetterRate());
        assertEquals(6, social.outcomes().size());
        assertEquals(List.of("Gamma"), social.campaigns().stream().map(Metrics.CampaignRow::name).toList());
    }

    @Test
    void channelsOutsideTheCampaignsInScopeAreNotInvented() {
        List<CallState> calls = List.of(call("1", "cmp_a", "paid_search", "booked", "100.00"));
        List<Metrics.CampaignInfo> onlyPaidSearch = CAMPAIGNS.stream().filter(c -> c.channel().equals("paid_search")).toList();
        assertEquals(List.of("paid_search"), Metrics.byChannel(calls, onlyPaidSearch, 0).stream().map(Metrics.ChannelRow::channel).toList());
    }

    @Test
    void noCallsAndNoCampaignsInScopeGivesNoChannels() {
        assertEquals(0, Metrics.byChannel(List.of(), List.of(), 0).size());
    }

    @Test
    void campaignRowsAreOrderedByCallsThenNameWithUnattributedLast() {
        List<CallState> calls = List.of(
                call("1", "cmp_b", "paid_search", "booked", "10.00"),
                call("2", "cmp_b", "paid_search", "booked", "10.00"),
                call("3", "cmp_a", "paid_search", "booked", "10.00"),
                call("4", null, "paid_search", "booked", "10.00"),
                call("5", null, "paid_search", "booked", "10.00"),
                call("6", null, "paid_search", "booked", "10.00"));
        List<String> names = Metrics.byChannel(calls, CAMPAIGNS, 0).get(0).campaigns().stream()
                .map(Metrics.CampaignRow::name).toList();
        assertEquals(List.of("Beta", "Alpha", "Unattributed"), names);
    }
}
