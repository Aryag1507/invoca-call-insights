package com.invoca.insights.api;

import com.invoca.insights.metrics.CallState;
import com.invoca.insights.metrics.Metrics;
import com.invoca.insights.store.CallStateRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.DateTimeException;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DashboardController {

    public record Dashboard(Instant asOf, Metrics.Kpis kpis, List<Metrics.ChannelCounts> channels) {}

    private final CallStateRepository calls;

    public DashboardController(CallStateRepository calls) {
        this.calls = calls;
    }

    @GetMapping("/api/dashboard")
    public Dashboard dashboard(@RequestParam(name = "asOf", required = false) String asOfText) {
        Instant asOf = asOfText == null ? calls.maxUpdatedAt() : parseInstant("asOf", asOfText);
        List<CallState> state = calls.currentState(asOf);
        return new Dashboard(asOf, Metrics.kpis(state), Metrics.byChannel(state));
    }

    private static Instant parseInstant(String name, String text) {
        try {
            // Normalising to UTC here makes an instant the database cannot represent fail now, as a 400.
            return OffsetDateTime.parse(text).withOffsetSameInstant(ZoneOffset.UTC).toInstant();
        } catch (DateTimeException e) {
            throw new BadRequestException(name + " is not a representable ISO-8601 instant: " + text);
        }
    }
}
