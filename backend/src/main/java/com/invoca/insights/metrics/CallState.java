package com.invoca.insights.metrics;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One call as it stands at the clock instant: the latest version visible at {@code asOf}. A {@code null}
 * outcome means pending: unknown, never imputed. Revenue is {@code null} until the call is booked and the
 * amount is recorded. {@code startedAt} and {@code locationId} place the call in time and in an office, which decides its
 * local-time bucket.
 */
public record CallState(String callId, String campaignId, String channel, boolean answered, String outcome,
                        BigDecimal revenue, Instant startedAt, String locationId) {
    /** The outcome as shown to users: an empty outcome is the explicit state {@code "pending"}. */
    public String outcomeOrPending() {
        return outcome == null ? "pending" : outcome;
    }
}
