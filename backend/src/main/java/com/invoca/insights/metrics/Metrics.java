package com.invoca.insights.metrics;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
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

    /** A campaign from the catalog, as far as counting needs to know it. The budget is a daily cap, not actual spend. */
    public record CampaignInfo(String id, String name, String channel, BigDecimal dailyBudgetUsd) {}

    /**
     * One campaign inside a channel. {@code campaignId} is {@code null} for the "Unattributed" row (calls with no
     * campaign). Rates are {@code null} when the row has no calls.
     *
     * <p>{@code spend} is a budget-based estimate (daily budget times the days in the window). {@code costPerBooking}
     * is {@code null} (n/a) with no spend or no bookings, and {@code roas} is {@code null} with no spend (it is 0.0 when
     * there is spend but no revenue). Neither is ever infinity.
     */
    public record CampaignRow(String campaignId, String name, int calls, Map<String, Integer> outcomes,
                              Double bookedRate, Double qualifiedOrBetterRate, BigDecimal bookedRevenue,
                              BigDecimal spend, BigDecimal costPerBooking, Double roas) {}

    /**
     * One marketing channel: call total, a count for each of the six outcome states (keys in {@link #OUTCOMES} order),
     * the two quality rates, booked revenue, and its campaigns. The campaign rows add up to the channel totals.
     *
     * <p>The efficiency figures use attributed calls only: {@code spend} is the sum of its campaigns' spend, and cost per
     * booking and ROAS leave out the Unattributed row's bookings and revenue (no campaign means no budget to charge).
     */
    public record ChannelRow(String channel, int calls, Map<String, Integer> outcomes, Double bookedRate,
                             Double qualifiedOrBetterRate, BigDecimal bookedRevenue, BigDecimal spend,
                             BigDecimal costPerBooking, Double roas, List<CampaignRow> campaigns) {}

    private static final BigDecimal SECONDS_PER_DAY = BigDecimal.valueOf(86_400);

    /**
     * Length of the spend window in whole seconds: from the range start (or the first call when there is none) to the
     * earlier of the range end (or the clock when there is none) and the clock. Never negative, so a clock before the
     * range start gives an empty window and n/a efficiency.
     */
    public static long spendWindowSeconds(Instant from, Instant to, Instant dataStart, Instant asOf) {
        Instant start = from != null ? from : dataStart;
        Instant end = to != null && to.isBefore(asOf) ? to : asOf;
        return Math.max(0, Duration.between(start, end).getSeconds());
    }

    /** Spend and efficiency for a group of campaigns; see {@link #efficiency}. */
    private record Efficiency(BigDecimal spend, BigDecimal costPerBooking, Double roas) {}

    /**
     * Estimated spend, cost per booking and ROAS from a budget-times-seconds total (spend is that total over 86,400).
     * Cost per booking is rounded half up to the cent in one division, so the rounding is never applied twice. With no
     * spend both figures are n/a (nothing to divide by). With spend but no bookings, cost per booking is n/a and ROAS is
     * 0.0: money went out and none came back.
     */
    private static Efficiency efficiency(BigDecimal budgetTimesSeconds, int bookings, BigDecimal revenue) {
        BigDecimal spend = budgetTimesSeconds.divide(SECONDS_PER_DAY, 2, RoundingMode.HALF_UP);
        if (budgetTimesSeconds.signum() == 0) return new Efficiency(spend, null, null);
        BigDecimal cost = bookings == 0 ? null
                : budgetTimesSeconds.divide(SECONDS_PER_DAY.multiply(BigDecimal.valueOf(bookings)), 2, RoundingMode.HALF_UP);
        double roas = revenue.multiply(SECONDS_PER_DAY).divide(budgetTimesSeconds, 12, RoundingMode.HALF_UP).doubleValue();
        return new Efficiency(spend, cost, roas);
    }

    /** Width of one volume bucket. */
    public enum Granularity {
        HOUR, DAY;

        /** Parses {@code "hour"} or {@code "day"}, case-insensitively; anything else is rejected. */
        public static Granularity parse(String text) {
            return switch (text.toLowerCase()) {
                case "hour" -> HOUR;
                case "day" -> DAY;
                default -> throw new IllegalArgumentException("granularity must be hour or day, got: " + text);
            };
        }
    }

    /**
     * One volume bucket. {@code start} is a local wall-clock time, {@code 2026-10-01T07:00:00} for an hour or
     * {@code 2026-10-01} for a day; it is local to each call's own office, so it carries no zone. {@code partial} means
     * the bucket is not fully inside the data: in some office zone it starts before the first call or ends after the
     * clock.
     */
    public record Bucket(String start, int calls, boolean partial) {}

    /** Call counts per local-time bucket; the bucket counts always add up to the number of calls. */
    public record Timeseries(String granularity, List<Bucket> buckets) {}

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
     * Groups calls by marketing channel, largest first (ties by name). Channels with a campaign in scope are listed even
     * with no calls. Within each channel, every catalog campaign of that channel gets a row, even with no calls, so the
     * drill-down is complete. Calls with no campaign go to an
     * "Unattributed" row, listed last and only when such calls exist. Every outcome count is zero-filled, so the six
     * counts always sum to the total. Each row also carries estimated spend over {@code spendWindowSeconds} and the
     * efficiency figures derived from it (campaigns with no calls still count their budget).
     */
    public static List<ChannelRow> byChannel(List<CallState> calls, List<CampaignInfo> campaigns, long spendWindowSeconds) {
        Map<String, Tally> channels = new TreeMap<>();
        Map<String, Map<String, Tally>> byCampaign = new HashMap<>();
        for (CallState c : calls) {
            channels.computeIfAbsent(c.channel(), k -> new Tally()).add(c);
            String key = c.campaignId() == null ? UNATTRIBUTED : c.campaignId();
            byCampaign.computeIfAbsent(c.channel(), k -> new HashMap<>()).computeIfAbsent(key, k -> new Tally()).add(c);
        }
        // A channel whose campaigns are in scope is listed even with no calls, as a zero row, so a channel (or campaign)
        // that is spending but getting no calls does not just disappear.
        for (CampaignInfo info : campaigns) channels.computeIfAbsent(info.channel(), k -> new Tally());
        List<ChannelRow> out = new ArrayList<>();
        BigDecimal windowSeconds = BigDecimal.valueOf(spendWindowSeconds);
        channels.forEach((channel, t) -> {
            Map<String, Tally> mine = byCampaign.getOrDefault(channel, Map.of());
            List<CampaignRow> rows = new ArrayList<>();
            BigDecimal channelBudgetSeconds = BigDecimal.ZERO;
            for (CampaignInfo info : campaigns) {
                if (!info.channel().equals(channel)) continue;
                BigDecimal budgetSeconds = info.dailyBudgetUsd().multiply(windowSeconds);
                channelBudgetSeconds = channelBudgetSeconds.add(budgetSeconds);
                rows.add(campaignRow(info.id(), info.name(), mine.get(info.id()), budgetSeconds));
            }
            // A call whose campaign is missing from the catalog is still counted, under its own id.
            Set<String> known = new HashSet<>();
            campaigns.forEach(i -> known.add(i.id()));
            mine.forEach((id, ct) -> {
                if (!id.equals(UNATTRIBUTED) && !known.contains(id)) rows.add(campaignRow(id, id, ct, BigDecimal.ZERO));
            });
            rows.sort(Comparator.comparingInt(CampaignRow::calls).reversed().thenComparing(CampaignRow::name));
            Tally unattributed = mine.get(UNATTRIBUTED);
            if (unattributed != null) rows.add(campaignRow(null, UNATTRIBUTED, unattributed, BigDecimal.ZERO));
            // Efficiency counts attributed calls only: take the Unattributed row's bookings and revenue back out.
            int attributedBookings = t.booked - (unattributed == null ? 0 : unattributed.booked);
            BigDecimal attributedRevenue = t.revenue.subtract(unattributed == null ? BigDecimal.ZERO : unattributed.revenue);
            Efficiency e = efficiency(channelBudgetSeconds, attributedBookings, attributedRevenue);
            out.add(new ChannelRow(channel, t.calls, t.outcomes, t.bookedRate(), t.qualifiedRate(), t.revenue, e.spend(),
                    e.costPerBooking(), e.roas(), rows));
        });
        out.sort(Comparator.comparingInt(ChannelRow::calls).reversed().thenComparing(ChannelRow::channel));
        return out;
    }

    /**
     * Counts calls per local wall-clock hour or day. Each call is placed using its own office's time zone (real zone
     * rules, so daylight-saving shifts are honoured), which is why the same instant can land in different hours for
     * different offices. A repeated wall-clock hour (clocks going back) is one bucket.
     *
     * <p>Buckets are zero-filled from the earliest to the latest key among the calls and the range edges, so gaps show
     * as zero and the counts always add up to the number of calls. The range edges are read in office local time: the
     * start in the westernmost zone, the end (exclusive) in the easternmost, so a range ending just after the last call
     * never adds a local day that has not happened in any office. Edges are clamped to the data span (first call to the
     * clock), so a far-off date cannot create a huge series. With no calls and no range there are no buckets.
     *
     * @param zones     office id to its time zone
     * @param dataStart start of the first call in the data, for the partial rule
     * @param dataEnd   start of the last call in the data, so a range ending just past it is not treated as a cut
     * @param asOf      the clock instant, for the partial rule
     */
    public static Timeseries volume(List<CallState> calls, Granularity granularity, Map<String, ZoneId> zones, Instant from,
                                    Instant to, Instant dataStart, Instant dataEnd, Instant asOf) {
        Map<LocalDateTime, Integer> counts = new TreeMap<>();
        for (CallState c : calls) {
            LocalDateTime local = c.startedAt().atZone(zones.get(c.locationId())).toLocalDateTime();
            counts.merge(bucketKey(local, granularity), 1, Integer::sum);
        }
        LocalDateTime lo = counts.isEmpty() ? null : ((TreeMap<LocalDateTime, Integer>) counts).firstKey();
        LocalDateTime hi = counts.isEmpty() ? null : ((TreeMap<LocalDateTime, Integer>) counts).lastKey();
        Set<ZoneId> distinctZones = new HashSet<>(zones.values());
        // Range edges only add empty buckets inside the data's span: nothing exists before the first call or after the
        // clock, and an unbounded edge would otherwise zero-fill years. A range that is empty after clamping adds none.
        Instant edgeFrom = from == null ? null : (from.isBefore(dataStart) ? dataStart : from);
        Instant edgeTo = to == null ? null : (to.isAfter(asOf.plusSeconds(1)) ? asOf.plusSeconds(1) : to);
        if (edgeFrom != null && edgeTo != null && !edgeFrom.isBefore(edgeTo)) {
            edgeFrom = null;
            edgeTo = null;
        }
        if (edgeFrom != null) {
            LocalDateTime edge = earliestLocal(edgeFrom, distinctZones, granularity);
            lo = lo == null || edge.isBefore(lo) ? edge : lo;
        }
        if (edgeTo != null) {
            LocalDateTime edge = latestLocal(edgeTo.minusNanos(1), distinctZones, granularity);
            hi = hi == null || edge.isAfter(hi) ? edge : hi;
        }
        List<Bucket> buckets = new ArrayList<>();
        if (lo != null && hi != null) {
            for (LocalDateTime k = lo; !k.isAfter(hi); k = next(k, granularity)) {
                buckets.add(new Bucket(label(k, granularity), counts.getOrDefault(k, 0),
                        partial(k, granularity, distinctZones, from, to, dataStart, dataEnd, asOf)));
            }
        }
        return new Timeseries(granularity.name().toLowerCase(), buckets);
    }

    /** The bucket of an instant in whichever office zone has the earliest local clock (the western-most). */
    private static LocalDateTime earliestLocal(Instant t, Set<ZoneId> zones, Granularity g) {
        return zones.stream().map(z -> bucketKey(t.atZone(z).toLocalDateTime(), g)).min(Comparator.naturalOrder()).orElseThrow();
    }

    /** The bucket of an instant in whichever office zone has the latest local clock (the eastern-most). */
    private static LocalDateTime latestLocal(Instant t, Set<ZoneId> zones, Granularity g) {
        return zones.stream().map(z -> bucketKey(t.atZone(z).toLocalDateTime(), g)).max(Comparator.naturalOrder()).orElseThrow();
    }

    /** The start of the hour or day that contains a local time. */
    private static LocalDateTime bucketKey(LocalDateTime local, Granularity g) {
        return g == Granularity.HOUR ? local.truncatedTo(ChronoUnit.HOURS) : local.toLocalDate().atStartOfDay();
    }

    private static LocalDateTime next(LocalDateTime key, Granularity g) {
        return g == Granularity.HOUR ? key.plusHours(1) : key.plusDays(1);
    }

    private static String label(LocalDateTime key, Granularity g) {
        return g == Granularity.HOUR ? DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(key)
                : DateTimeFormatter.ISO_LOCAL_DATE.format(key);
    }

    /**
     * A bucket is partial if, in ANY office zone, its local interval is only partly inside what is known: it starts
     * before the first call or before the selected range starts, or it ends after the clock or after the selected range
     * ends. A range end counts only when it falls inside the data; one at or past the last call (such as the "All time"
     * preset's) cuts nothing. Ending exactly at a boundary is complete.
     */
    private static boolean partial(LocalDateTime key, Granularity g, Set<ZoneId> zones, Instant from, Instant to,
                                   Instant dataStart, Instant dataEnd, Instant asOf) {
        LocalDateTime end = next(key, g);
        boolean rangeEndCuts = to != null && !to.isAfter(dataEnd);
        for (ZoneId z : zones) {
            Instant start = key.atZone(z).toInstant();
            Instant finish = end.atZone(z).toInstant();
            if (start.isBefore(dataStart) || finish.isAfter(asOf)) return true;
            if (from != null && start.isBefore(from)) return true;
            if (rangeEndCuts && finish.isAfter(to)) return true;
        }
        return false;
    }

    /** A campaign row from its tally ({@code null} means no calls, shown as zeros) and its budget times the window seconds. */
    private static CampaignRow campaignRow(String id, String name, Tally t, BigDecimal budgetSeconds) {
        Tally x = t == null ? new Tally() : t;
        Efficiency e = efficiency(budgetSeconds, x.booked, x.revenue);
        return new CampaignRow(id, name, x.calls, x.outcomes, x.bookedRate(), x.qualifiedRate(), x.revenue, e.spend(),
                e.costPerBooking(), e.roas());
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
