package com.invoca.insights.load;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The data checks. Pure: it takes parsed rows and reference data and returns how many violations each
 * check found, so every check can be tested with deliberately corrupted hand-built input. Counting units
 * differ by check: {@code fixed_fields} counts calls, {@code no_regression} counts adjacent version pairs, and the
 * rest count rows. Versions are judged in {@code (updated_at, row_seq)} order, never file order, because for 13 calls
 * the file order is not the time order.
 */
public final class DataValidator {

    /** Names of the checks, in the order they are reported and logged. */
    public static final List<String> CHECKS = List.of("fixed_fields", "no_regression", "answered_false_outcome",
            "answered_true_agent", "revenue_only_booked", "duration_matches", "campaign_resolves",
            "location_resolves", "channel_matches_campaign");

    /** Fields that must never differ across versions of one call. */
    private static final List<Function<CallVersionRow, Object>> FIXED = List.of(
            CallVersionRow::startedAt, CallVersionRow::endedAt, CallVersionRow::durationSeconds,
            CallVersionRow::callerHash, CallVersionRow::trackingNumber, CallVersionRow::campaignId, CallVersionRow::channel,
            CallVersionRow::locationId, CallVersionRow::answered, CallVersionRow::agentId);

    private static final Comparator<CallVersionRow> VERSION_ORDER =
            Comparator.comparing(CallVersionRow::updatedAt).thenComparingInt(CallVersionRow::rowSeq);

    private DataValidator() {}

    /**
     * Runs every check.
     *
     * @param rows             every row of calls.csv
     * @param campaignChannels campaign id to its channel
     * @param locationIds      ids of the known offices
     * @return violation count per check, containing every name in {@link #CHECKS}, zero for a clean check
     */
    public static Map<String, Integer> validate(List<CallVersionRow> rows, Map<String, String> campaignChannels,
                                                Set<String> locationIds) {
        Map<String, Integer> out = new LinkedHashMap<>();
        CHECKS.forEach(c -> out.put(c, 0));

        Map<String, List<CallVersionRow>> byCall = rows.stream()
                .collect(Collectors.groupingBy(CallVersionRow::callId, LinkedHashMap::new, Collectors.toList()));
        for (List<CallVersionRow> versions : byCall.values()) {
            List<CallVersionRow> ordered = new ArrayList<>(versions);
            ordered.sort(VERSION_ORDER);
            CallVersionRow first = ordered.get(0);
            if (ordered.stream().anyMatch(v -> FIXED.stream().anyMatch(f -> !Objects.equals(f.apply(first), f.apply(v))))) {
                out.merge("fixed_fields", 1, Integer::sum);
            }
            for (int i = 1; i < ordered.size(); i++) {
                if (regressed(ordered.get(i - 1), ordered.get(i))) out.merge("no_regression", 1, Integer::sum);
            }
        }

        for (CallVersionRow r : rows) {
            if (!r.answered() && !("missed".equals(r.outcome()) || "voicemail".equals(r.outcome()))) {
                out.merge("answered_false_outcome", 1, Integer::sum);
            }
            if (r.answered() && r.agentId() == null) out.merge("answered_true_agent", 1, Integer::sum);
            if (r.revenue() != null && !"booked".equals(r.outcome())) out.merge("revenue_only_booked", 1, Integer::sum);
            if (r.durationSeconds() != Duration.between(r.startedAt(), r.endedAt()).getSeconds()) {
                out.merge("duration_matches", 1, Integer::sum);
            }
            if (r.campaignId() != null) {
                String campaignChannel = campaignChannels.get(r.campaignId());
                if (campaignChannel == null) out.merge("campaign_resolves", 1, Integer::sum);
                else if (!campaignChannel.equals(r.channel())) out.merge("channel_matches_campaign", 1, Integer::sum);
            }
            if (!locationIds.contains(r.locationId())) out.merge("location_resolves", 1, Integer::sum);
        }
        return out;
    }

    /** A known outcome never becomes empty or different; known revenue never disappears or changes amount. */
    /** A known outcome never becomes empty or different; known revenue never disappears or changes amount. */
    private static boolean regressed(CallVersionRow prev, CallVersionRow cur) {
        if (prev.outcome() != null && !prev.outcome().equals(cur.outcome())) return true;
        return prev.revenue() != null && (cur.revenue() == null || prev.revenue().compareTo(cur.revenue()) != 0);
    }
}
