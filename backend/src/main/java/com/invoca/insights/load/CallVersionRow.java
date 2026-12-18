package com.invoca.insights.load;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One row of {@code calls.csv}, which is one version of a call: the file is an append-only event log, so a call
 * can appear two or three times as its outcome and revenue arrive. Empty CSV cells are {@code null}.
 *
 * @param rowSeq file position, counting from 1. It is the tie-breaker when two versions share an {@code updated_at}.
 */
public record CallVersionRow(int rowSeq, String callId, Instant startedAt, Instant endedAt, int durationSeconds,
                             String callerHash, String trackingNumber, String campaignId, String channel, String locationId,
                             boolean answered, String outcome, BigDecimal revenue, String agentId,
                             Instant updatedAt) {}
