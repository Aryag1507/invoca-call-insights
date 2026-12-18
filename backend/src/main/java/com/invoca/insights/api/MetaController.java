package com.invoca.insights.api;

import com.invoca.insights.metrics.Metrics;
import com.invoca.insights.store.CallStateRepository;
import com.invoca.insights.store.CatalogRepository;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/meta}: everything the UI needs before its first dashboard request, namely the clock bounds
 * (earliest and latest {@code updated_at}), the span of call start times, and the channel, campaign and office catalogs.
 */
@RestController
public class MetaController {

    private final CallStateRepository calls;
    private final CatalogRepository catalog;

    /** Wired by Spring; both repositories are read-only. */
    public MetaController(CallStateRepository calls, CatalogRepository catalog) {
        this.calls = calls;
        this.catalog = catalog;
    }

    /**
     * Response body of {@code /api/meta}.
     *
     * @param clock     bounds and default of the as-of clock
     * @param dataStart earliest call {@code started_at}
     * @param dataEnd   latest call {@code started_at}
     * @param outcomes  the six outcome states, in display order ("pending" is the state of an empty outcome)
     */
    public record Meta(ClockDto clock, Instant dataStart, Instant dataEnd, List<String> channels,
                       List<CatalogRepository.Campaign> campaigns, List<CatalogRepository.Location> locations,
                       List<String> outcomes) {}

    /**
     * Clock bounds: the earliest and latest {@code updated_at} in the data. The default is the latest,
     * which is the "FINAL" state. Serialised with the JSON key {@code default}, a Java keyword.
     */
    public record ClockDto(Instant min, Instant max, @com.fasterxml.jackson.annotation.JsonProperty("default") Instant defaultAsOf) {}

    /** Returns the clock bounds and the catalogs. The default clock instant is the latest {@code updated_at}. */
    @GetMapping("/api/meta")
    public Meta meta() {
        Instant max = calls.maxUpdatedAt();
        return new Meta(new ClockDto(calls.minUpdatedAt(), max, max), calls.minStartedAt(), calls.maxStartedAt(),
                catalog.channels(), catalog.campaigns(), catalog.locations(), Metrics.OUTCOMES);
    }
}
