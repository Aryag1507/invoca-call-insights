package com.invoca.insights.api;

import com.invoca.insights.metrics.Metrics;
import com.invoca.insights.store.CallStateRepository;
import com.invoca.insights.store.CatalogRepository;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MetaController {

    private final CallStateRepository calls;
    private final CatalogRepository catalog;

    public MetaController(CallStateRepository calls, CatalogRepository catalog) {
        this.calls = calls;
        this.catalog = catalog;
    }

    public record Meta(ClockDto clock, Instant dataStart, Instant dataEnd, List<String> channels,
                       List<CatalogRepository.Campaign> campaigns, List<CatalogRepository.Location> locations,
                       List<String> outcomes) {}

    public record ClockDto(Instant min, Instant max, @com.fasterxml.jackson.annotation.JsonProperty("default") Instant defaultAsOf) {}

    @GetMapping("/api/meta")
    public Meta meta() {
        Instant max = calls.maxUpdatedAt();
        return new Meta(new ClockDto(calls.minUpdatedAt(), max, max), calls.minStartedAt(), calls.maxStartedAt(),
                catalog.channels(), catalog.campaigns(), catalog.locations(), Metrics.OUTCOMES);
    }
}
