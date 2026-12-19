package com.invoca.insights.metrics;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Pure counting functions over current-state calls: no Spring, no database. The unit of every count
 * is a call, never a raw CSV row, and an empty outcome counts as "pending" in every denominator.
 */
public final class Metrics {

    /** The six outcome states in display order. "pending" is the state of a call with no outcome yet. */
    public static final List<String> OUTCOMES =
            List.of("booked", "qualified_lead", "not_qualified", "missed", "voicemail", "pending");

    /**
     * Headline figures. Rates are unrounded fractions in [0, 1] and {@code null} when there are no calls
     * (n/a, never 0). Pending calls are in every denominator.
     *
     * @param answerRate            answered / calls
     * @param bookedRate            booked / calls
     * @param qualifiedOrBetterRate (booked + qualified_lead) / calls
     * @param bookedRevenue         sum of revenue on booked calls only; zero when there are none
     */
    public record Kpis(int calls, int bookedCount, Double answerRate, Double bookedRate, Double qualifiedOrBetterRate,
                       BigDecimal bookedRevenue) {}

    /** A campaign from the catalog, as far as counting needs to know it. */
    public record CampaignInfo(String id, String name, String channel) {}

    /**
     * One campaign inside a channel. {@code campaignId} is {@code null} for the "Unattributed" row (calls with no
     * campaign). Rates are {@code null} when the row has no calls.
     */
    public record CampaignRow(String campaignId, String name, int calls, Map<String, Integer> outcomes,
                              Double bookedRate, Double qualifiedOrBetterRate, BigDecimal bookedRevenue) {}

    /**
     * One marketing channel: call total, a count for each of the six outcome states (keys in {@link #OUTCOMES} order),
     * the two quality rates, booked revenue, and its campaigns. The campaign rows add up to the channel totals.
     */
    public record ChannelRow(String channel, int calls, Map<String, Integer> outcomes, Double bookedRate,
                             Double qualifiedOrBetterRate, BigDecimal bookedRevenue, List<CampaignRow> campaigns) {}

    private static final String UNATTRIBUTED = "Unattributed";

    /** Running counts for one group of calls (a channel or a campaign). */
    private static final class Tally {
        int calls;
        int booked;
        int qualified;
        BigDecimal revenue = BigDecimal.ZERO;
        final Map<String, Integer> outcomes = zeroOutcomes();

        void add(CallState c) {
            calls++;
            outcomes.merge(c.outcomeOrPending(), 1, Integer::sum);
            if ("booked".equals(c.outcome())) {
                booked++;
                if (c.revenue() != null) revenue = revenue.add(c.revenue());
            }
            if ("booked".equals(c.outcome()) || "qualified_lead".equals(c.outcome())) qualified++;
        }

        Double bookedRate() {
            return rate(booked, calls);
        }

        Double qualifiedRate() {
            return rate(qualified, calls);
        }
    }

    private Metrics() {}

    /** Computes the headline figures over the given current-state calls. */
    public static Kpis kpis(List<CallState> calls) {
        int answered = 0;
        Tally t = new Tally();
        for (CallState c : calls) {
            if (c.answered()) answered++;
            t.add(c);
        }
        return new Kpis(t.calls, t.booked, rate(answered, t.calls), t.bookedRate(), t.qualifiedRate(), t.revenue);
    }

    /**
     * Groups calls by marketing channel, largest first (ties by name). Within each channel, every catalog campaign of
     * that channel gets a row, even with no calls, so the drill-down is complete. Calls with no campaign go to an
     * "Unattributed" row, listed last and only when such calls exist. Every outcome count is zero-filled, so the six
     * counts always sum to the total.
     */
    public static List<ChannelRow> byChannel(List<CallState> calls, List<CampaignInfo> campaigns) {
        Map<String, Tally> channels = new TreeMap<>();
        Map<String, Map<String, Tally>> byCampaign = new HashMap<>();
        for (CallState c : calls) {
            channels.computeIfAbsent(c.channel(), k -> new Tally()).add(c);
            String key = c.campaignId() == null ? UNATTRIBUTED : c.campaignId();
            byCampaign.computeIfAbsent(c.channel(), k -> new HashMap<>()).computeIfAbsent(key, k -> new Tally()).add(c);
        }
        List<ChannelRow> out = new ArrayList<>();
        channels.forEach((channel, t) -> {
            Map<String, Tally> mine = byCampaign.get(channel);
            List<CampaignRow> rows = new ArrayList<>();
            for (CampaignInfo info : campaigns) {
                if (info.channel().equals(channel)) rows.add(campaignRow(info.id(), info.name(), mine.get(info.id())));
            }
            // A call whose campaign is missing from the catalog is still counted, under its own id.
            Set<String> known = new HashSet<>();
            campaigns.forEach(i -> known.add(i.id()));
            mine.forEach((id, ct) -> {
                if (!id.equals(UNATTRIBUTED) && !known.contains(id)) rows.add(campaignRow(id, id, ct));
            });
            rows.sort(Comparator.comparingInt(CampaignRow::calls).reversed().thenComparing(CampaignRow::name));
            if (mine.containsKey(UNATTRIBUTED)) rows.add(campaignRow(null, UNATTRIBUTED, mine.get(UNATTRIBUTED)));
            out.add(new ChannelRow(channel, t.calls, t.outcomes, t.bookedRate(), t.qualifiedRate(), t.revenue, rows));
        });
        out.sort(Comparator.comparingInt(ChannelRow::calls).reversed().thenComparing(ChannelRow::channel));
        return out;
    }

    /** A campaign row from its tally; {@code null} means the campaign has no calls, shown as zeros. */
    private static CampaignRow campaignRow(String id, String name, Tally t) {
        Tally x = t == null ? new Tally() : t;
        return new CampaignRow(id, name, x.calls, x.outcomes, x.bookedRate(), x.qualifiedRate(), x.revenue);
    }

    private static Map<String, Integer> zeroOutcomes() {
        Map<String, Integer> m = new LinkedHashMap<>();
        OUTCOMES.forEach(o -> m.put(o, 0));
        return m;
    }

    /** {@code part / whole}, or {@code null} (n/a) when {@code whole} is zero. */
    private static Double rate(int part, int whole) {
        return whole == 0 ? null : (double) part / whole;
    }
}
