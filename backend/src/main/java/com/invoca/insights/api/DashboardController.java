package com.invoca.insights.api;

import com.invoca.insights.metrics.CallState;
import com.invoca.insights.metrics.Metrics;
import com.invoca.insights.store.CallFilter;
import com.invoca.insights.store.CallStateRepository;
import com.invoca.insights.store.CatalogRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/dashboard}: one consistent snapshot of the dashboard at a single clock instant. Every number comes from
 * the same filtered current-state rows, so no panel can disagree with another. Parameters (all optional):
 * {@code asOf}, {@code from} (inclusive) and {@code to} (exclusive) call start instants, repeatable {@code channel},
 * {@code campaign} (an id or {@code unattributed}) and {@code outcome} (an outcome or {@code pending}), and
 * {@code granularity} ({@code hour} or {@code day}).
 */
@RestController
public class DashboardController {

    /** Instants outside these years are rejected: they are never real data and only invite absurd ranges. */
    private static final int MIN_YEAR = 1900;
    private static final int MAX_YEAR = 2200;

    /** The call-start range that was applied; a null end is unbounded. */
    public record Range(Instant from, Instant to) {}

    /**
     * Response body of {@code /api/dashboard}.
     *
     * @param asOf       the clock instant the figures belong to (echoed so the client can tell which request this answers)
     * @param range      the call-start range applied
     * @param kpis       headline figures over every call in scope
     * @param channels   per-channel outcome counts and campaign rows, largest channel first
     * @param timeseries calls per local-time bucket
     */
    public record Dashboard(Instant asOf, Range range, Metrics.Kpis kpis, List<Metrics.ChannelRow> channels,
                            Metrics.Timeseries timeseries) {}

    private final CallStateRepository calls;
    private final CatalogRepository catalog;

    /** Wired by Spring. */
    public DashboardController(CallStateRepository calls, CatalogRepository catalog) {
        this.calls = calls;
        this.catalog = catalog;
    }

    /**
     * Computes the dashboard at {@code asOf} for the calls that match every filter.
     *
     * @throws BadRequestException (mapped to HTTP 400) for an unrepresentable instant, {@code from} after {@code to}, or an
     *                             unknown outcome, channel, campaign or granularity
     */
    @GetMapping("/api/dashboard")
    public Dashboard dashboard(@RequestParam(name = "asOf", required = false) String asOfText,
                               @RequestParam(name = "from", required = false) String fromText,
                               @RequestParam(name = "to", required = false) String toText,
                               @RequestParam(name = "channel", required = false) List<String> channels,
                               @RequestParam(name = "campaign", required = false) List<String> campaignIds,
                               @RequestParam(name = "outcome", required = false) List<String> outcomes,
                               @RequestParam(name = "granularity", defaultValue = "hour") String granularityText) {
        Instant asOf = asOfText == null ? calls.maxUpdatedAt() : parseInstant("asOf", asOfText);
        Instant from = fromText == null ? null : parseInstant("from", fromText);
        Instant to = toText == null ? null : parseInstant("to", toText);
        if (from != null && to != null && from.isAfter(to)) throw new BadRequestException("from must not be after to");

        List<CatalogRepository.Campaign> catalogCampaigns = catalog.campaigns();
        List<String> channelFilter = channels == null ? List.of() : channels;
        List<String> campaignFilter = campaignIds == null ? List.of() : campaignIds;
        List<String> outcomeFilter = outcomes == null ? List.of() : outcomes;
        requireKnown("channel", channelFilter, catalog.channels());
        requireKnown("campaign", campaignFilter, concat(catalogCampaigns.stream().map(CatalogRepository.Campaign::id).toList(),
                CallFilter.UNATTRIBUTED));
        requireKnown("outcome", outcomeFilter, Metrics.OUTCOMES);
        Metrics.Granularity granularity = parseGranularity(granularityText);

        List<CallState> state = calls.currentState(asOf,
                new CallFilter(from, to, channelFilter, campaignFilter, outcomeFilter));
        // Only campaigns the filters select can appear in the drill-down, even as "No calls" rows.
        List<Metrics.CampaignInfo> campaigns = catalogCampaigns.stream()
                .filter(c -> channelFilter.isEmpty() || channelFilter.contains(c.channel()))
                .filter(c -> campaignFilter.isEmpty() || campaignFilter.contains(c.id()))
                .map(c -> new Metrics.CampaignInfo(c.id(), c.name(), c.channel())).toList();
        Map<String, ZoneId> zones = new HashMap<>();
        catalog.locations().forEach(l -> zones.put(l.id(), ZoneId.of(l.timezone())));
        return new Dashboard(asOf, new Range(from, to), Metrics.kpis(state), Metrics.byChannel(state, campaigns),
                Metrics.volume(state, granularity, zones, from, to, calls.minStartedAt(), calls.maxStartedAt(), asOf));
    }

    private static List<String> concat(List<String> values, String extra) {
        List<String> all = new ArrayList<>(values);
        all.add(extra);
        return all;
    }

    /** Rejects a filter value that is not in the list of known values, naming the allowed ones. */
    private static void requireKnown(String name, List<String> given, List<String> allowed) {
        for (String v : given) {
            if (!allowed.contains(v)) throw new BadRequestException("unknown " + name + ": " + v + " (allowed: " + allowed + ")");
        }
    }

    private static Metrics.Granularity parseGranularity(String text) {
        try {
            return Metrics.Granularity.parse(text);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
    }

    /** Parses an ISO-8601 instant with a zone and normalises it to UTC; anything else is a client error. */
    private static Instant parseInstant(String name, String text) {
        try {
            // Normalising to UTC here makes an instant the database cannot represent fail now, as a 400.
            OffsetDateTime utc = OffsetDateTime.parse(text).withOffsetSameInstant(ZoneOffset.UTC);
            if (utc.getYear() < MIN_YEAR || utc.getYear() > MAX_YEAR) {
                throw new BadRequestException(name + " must be between the years " + MIN_YEAR + " and " + MAX_YEAR + ": " + text);
            }
            return utc.toInstant();
        } catch (DateTimeException e) {
            throw new BadRequestException(name + " is not a representable ISO-8601 instant: " + text);
        }
    }
}
