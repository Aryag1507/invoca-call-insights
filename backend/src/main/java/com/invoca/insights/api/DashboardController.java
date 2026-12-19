package com.invoca.insights.api;

import com.invoca.insights.metrics.CallState;
import com.invoca.insights.metrics.Metrics;
import com.invoca.insights.store.CallStateRepository;
import com.invoca.insights.store.CatalogRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.DateTimeException;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/dashboard}: one consistent snapshot of the dashboard at a single clock instant. Every number
 * is computed from the same current-state rows, so no panel can disagree with another. Later milestones add filters,
 * the volume series and the feed to this one endpoint.
 */
@RestController
public class DashboardController {

    /**
     * Response body of {@code /api/dashboard}.
     *
     * @param asOf     the clock instant the figures belong to (echoed so the client can tell which request this answers)
     * @param kpis     headline figures over every call that exists at {@code asOf}
     * @param channels per-channel outcome counts, largest channel first
     */
    public record Dashboard(Instant asOf, Metrics.Kpis kpis, List<Metrics.ChannelRow> channels) {}

    private final CallStateRepository calls;
    private final CatalogRepository catalog;

    /** Wired by Spring. */
    public DashboardController(CallStateRepository calls, CatalogRepository catalog) {
        this.calls = calls;
        this.catalog = catalog;
    }

    /**
     * Computes the dashboard at {@code asOf}.
     *
     * @param asOfText an ISO-8601 instant with a zone or offset; absent means the latest {@code updated_at} (FINAL).
     *                 Any representable instant is accepted, including one before the first version (zero
     *                 calls, not an error).
     * @throws BadRequestException (mapped to HTTP 400) if the text is not a representable instant
     */
    @GetMapping("/api/dashboard")
    public Dashboard dashboard(@RequestParam(name = "asOf", required = false) String asOfText) {
        Instant asOf = asOfText == null ? calls.maxUpdatedAt() : parseInstant("asOf", asOfText);
        List<CallState> state = calls.currentState(asOf);
        List<Metrics.CampaignInfo> campaigns = catalog.campaigns().stream()
                .map(c -> new Metrics.CampaignInfo(c.id(), c.name(), c.channel())).toList();
        return new Dashboard(asOf, Metrics.kpis(state), Metrics.byChannel(state, campaigns));
    }

    /** Parses an ISO-8601 instant with a zone and normalises it to UTC; anything else is a client error. */
    private static Instant parseInstant(String name, String text) {
        try {
            // Normalising to UTC here makes an instant the database cannot represent fail now, as a 400.
            return OffsetDateTime.parse(text).withOffsetSameInstant(ZoneOffset.UTC).toInstant();
        } catch (DateTimeException e) {
            throw new BadRequestException(name + " is not a representable ISO-8601 instant: " + text);
        }
    }
}
