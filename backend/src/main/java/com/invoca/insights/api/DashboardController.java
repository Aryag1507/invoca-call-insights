package com.invoca.insights.api;

import com.invoca.insights.metrics.CallState;
import com.invoca.insights.metrics.Metrics;
import com.invoca.insights.store.CallStateRepository;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DashboardController {

    public record Dashboard(Instant asOf, Metrics.Kpis kpis, List<Metrics.ChannelCounts> channels) {}

    private final CallStateRepository calls;

    public DashboardController(CallStateRepository calls) {
        this.calls = calls;
    }

    @GetMapping("/api/dashboard")
    public Dashboard dashboard() {
        Instant asOf = calls.maxUpdatedAt();
        List<CallState> state = calls.currentState(asOf);
        return new Dashboard(asOf, Metrics.kpis(state), Metrics.byChannel(state));
    }
}
