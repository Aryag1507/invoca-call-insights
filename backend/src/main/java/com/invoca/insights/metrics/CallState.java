package com.invoca.insights.metrics;

import java.math.BigDecimal;

/**
 * One call as it stands at the clock instant: the latest version visible at {@code asOf}. A {@code null}
 * outcome means pending: unknown, never imputed. Revenue is {@code null} until the call is booked and the
 * amount is recorded.
 */
public record CallState(String callId, String campaignId, String channel, boolean answered,
                        String outcome, BigDecimal revenue) {
    /** The outcome as shown to users: an empty outcome is the explicit state {@code "pending"}. */
    public String outcomeOrPending() {
        return outcome == null ? "pending" : outcome;
    }
}
