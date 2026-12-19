package com.invoca.insights.store;

import java.time.Instant;
import java.util.List;

/**
 * The dashboard filters, applied to each call's current state. Filters combine with AND; several values of one filter
 * combine with OR.
 *
 * @param from      earliest call start, inclusive; null means unbounded
 * @param to        call start must be before this instant (exclusive); null means unbounded
 * @param channels  marketing channels; empty means any
 * @param campaigns campaign ids, where {@code "unattributed"} stands for calls with no campaign; empty means any
 * @param outcomes  outcome states, where {@code "pending"} stands for an empty outcome; empty means any
 */
public record CallFilter(Instant from, Instant to, List<String> channels, List<String> campaigns, List<String> outcomes) {

    /** Campaign filter value that selects calls with no campaign. */
    public static final String UNATTRIBUTED = "unattributed";

    /** Outcome filter value that selects calls whose outcome is still unknown. */
    public static final String PENDING = "pending";

    /** No filtering at all. */
    public static final CallFilter NONE = new CallFilter(null, null, List.of(), List.of(), List.of());
}
