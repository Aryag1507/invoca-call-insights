package com.invoca.insights.metrics;

import java.math.BigDecimal;

/** One call as of the clock instant. A null outcome means pending. */
public record CallState(String callId, String campaignId, String channel, boolean answered,
                        String outcome, BigDecimal revenue) {
    public String outcomeOrPending() {
        return outcome == null ? "pending" : outcome;
    }
}
