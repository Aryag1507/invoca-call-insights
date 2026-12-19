package com.invoca.insights.store;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One activity-feed event: a call being received, or a pending call's outcome arriving. {@code eventTime} is when the system
 * recorded the event. Every other field is the call's current state (not its state at the event), so a call received while
 * pending shows its outcome once it resolves.
 *
 * @param type {@code call_received} or {@code outcome_resolved}
 */
public record FeedEvent(String type, Instant eventTime, String callId, String campaignId, String channel, String outcome,
                        BigDecimal revenue, Instant startedAt, int durationSeconds, String locationId) {}
