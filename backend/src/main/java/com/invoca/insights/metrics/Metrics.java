package com.invoca.insights.metrics;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /** One channel's call total and its count for each of the six outcome states, keys in {@link Metrics#OUTCOMES} order. */
    public record ChannelCounts(String channel, int calls, Map<String, Integer> outcomes) {}

    private Metrics() {}

    /** Computes the headline figures over the given current-state calls. */
    public static Kpis kpis(List<CallState> calls) {
        int n = calls.size();
        int answered = 0, booked = 0, qualified = 0;
        BigDecimal revenue = BigDecimal.ZERO;
        for (CallState c : calls) {
            if (c.answered()) answered++;
            if ("booked".equals(c.outcome())) booked++;
            if ("booked".equals(c.outcome()) || "qualified_lead".equals(c.outcome())) qualified++;
            if ("booked".equals(c.outcome()) && c.revenue() != null) revenue = revenue.add(c.revenue());
        }
        return new Kpis(n, booked, rate(answered, n), rate(booked, n), rate(qualified, n), revenue);
    }

    /**
     * Groups calls by marketing channel. Every channel present gets all six outcome states, zero-filled, so the six
     * counts always sum to the channel total. Channels are ordered by calls descending, then by name.
     */
    public static List<ChannelCounts> byChannel(List<CallState> calls) {
        Map<String, Map<String, Integer>> byChannel = new TreeMap<>();
        for (CallState c : calls) {
            Map<String, Integer> m = byChannel.computeIfAbsent(c.channel(), k -> zeroOutcomes());
            m.merge(c.outcomeOrPending(), 1, Integer::sum);
        }
        List<ChannelCounts> out = new ArrayList<>();
        byChannel.forEach((ch, m) -> out.add(new ChannelCounts(ch, m.values().stream().mapToInt(i -> i).sum(), m)));
        out.sort(Comparator.comparingInt(ChannelCounts::calls).reversed().thenComparing(ChannelCounts::channel));
        return out;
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
