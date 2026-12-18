package com.invoca.insights.metrics;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Pure counting functions. No Spring, no database. */
public final class Metrics {

    public static final List<String> OUTCOMES =
            List.of("booked", "qualified_lead", "not_qualified", "missed", "voicemail", "pending");

    public record Kpis(int calls, int bookedCount, Double answerRate, Double bookedRate, Double qualifiedOrBetterRate,
                       BigDecimal bookedRevenue) {}

    public record ChannelCounts(String channel, int calls, Map<String, Integer> outcomes) {}

    private Metrics() {}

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

    /** Channels with all six outcome states (zero-filled), largest first. */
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

    /** null means n/a: no calls, no rate. */
    private static Double rate(int part, int whole) {
        return whole == 0 ? null : (double) part / whole;
    }
}
