package com.invoca.insights.load;

import java.math.BigDecimal;
import java.time.Instant;

/** One row of calls.csv. Empty CSV cells are null; rowSeq is the 1-based file position. */
public record CallVersionRow(int rowSeq, String callId, Instant startedAt, Instant endedAt, int durationSeconds,
                             String callerHash, String trackingNumber, String campaignId, String channel, String locationId,
                             boolean answered, String outcome, BigDecimal revenue, String agentId,
                             Instant updatedAt) {}
