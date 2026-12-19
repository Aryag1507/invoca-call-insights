package com.invoca.insights.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Local-time bucketing, zero-fill and the partial-bucket rule, on hand-built calls. */
class VolumeTest {

    /** The five office zones in the data. */
    private static final Map<String, ZoneId> ZONES = Map.of(
            "ny", ZoneId.of("America/New_York"), "chi", ZoneId.of("America/Chicago"),
            "den", ZoneId.of("America/Denver"), "phx", ZoneId.of("America/Phoenix"),
            "la", ZoneId.of("America/Los_Angeles"));

    private static final Instant DATA_START = Instant.parse("2026-09-01T00:39:12Z");
    private static final Instant DATA_END = Instant.parse("2026-10-30T02:22:51Z");
    private static final Instant FINAL = Instant.parse("2026-11-01T13:33:15Z");

    private static CallState call(String id, String office, String startedAt) {
        return new CallState(id, "cmp_01", "paid_search", true, "booked", null, Instant.parse(startedAt), office);
    }

    private static Metrics.Timeseries volume(List<CallState> calls, Metrics.Granularity g, Instant from, Instant to,
                                             Instant asOf) {
        return Metrics.volume(calls, g, ZONES, from, to, DATA_START, DATA_END, asOf);
    }

    private static Map<String, Integer> counts(Metrics.Timeseries ts) {
        Map<String, Integer> m = new LinkedHashMap<>();
        ts.buckets().forEach(b -> m.put(b.start(), b.calls()));
        return m;
    }

    @Test
    void denverVsPhoenixSameInstantDifferentHour() {
        // 18:00Z in July: Denver is on daylight time (UTC-6), Phoenix never changes (UTC-7).
        List<CallState> calls = List.of(call("1", "den", "2026-07-15T18:00:00Z"), call("2", "phx", "2026-07-15T18:00:00Z"));
        Map<String, Integer> c = counts(volume(calls, Metrics.Granularity.HOUR, null, null, FINAL));
        assertEquals(1, c.get("2026-07-15T12:00:00"));
        assertEquals(1, c.get("2026-07-15T11:00:00"));
        assertEquals(2, c.values().stream().mapToInt(i -> i).sum());
    }

    @Test
    void dstEndRollover() {
        // 2026-11-01: New York repeats 01:00 to 02:00. Both instants have the same wall-clock hour and share a bucket.
        List<CallState> calls = List.of(call("1", "ny", "2026-11-01T05:30:00Z"), call("2", "ny", "2026-11-01T06:30:00Z"),
                call("3", "ny", "2026-11-01T08:10:00Z"));
        Map<String, Integer> hourly = counts(volume(calls, Metrics.Granularity.HOUR, null, null, FINAL));
        assertEquals(2, hourly.get("2026-11-01T01:00:00"));
        assertEquals(3, hourly.values().stream().mapToInt(i -> i).sum());
        assertEquals(List.of("2026-11-01"), List.copyOf(counts(volume(calls, Metrics.Granularity.DAY, null, null, FINAL)).keySet()));
    }

    @Test
    void localDayDiffersFromUtcDay() {
        // 02:30Z on 10-30 is still 10-29 evening in every US office zone.
        Map<String, Integer> c = counts(volume(List.of(call("1", "la", "2026-10-30T02:30:00Z")),
                Metrics.Granularity.DAY, null, null, FINAL));
        assertEquals(Map.of("2026-10-29", 1), c);
    }

    @Test
    void gapsBetweenCallsAreZeroFilled() {
        List<CallState> calls = List.of(call("1", "phx", "2026-10-01T17:10:00Z"), call("2", "phx", "2026-10-01T20:40:00Z"));
        Map<String, Integer> c = counts(volume(calls, Metrics.Granularity.HOUR, null, null, FINAL));
        assertEquals(List.of("2026-10-01T10:00:00", "2026-10-01T11:00:00", "2026-10-01T12:00:00", "2026-10-01T13:00:00"),
                List.copyOf(c.keySet()));
        assertEquals(List.of(1, 0, 0, 1), List.copyOf(c.values()));
    }

    @Test
    void rangeEdgesExtendTheZeroFillInOfficeLocalTimeWithToExclusive() {
        // 00:00Z to 03:00Z (exclusive) on 10-01. The earliest local clock is Los Angeles (UTC-7): 09-30 17:00. The latest
        // is New York (UTC-4): 02:59:59Z is 22:59 on 09-30, so the last hour is 22:00.
        Metrics.Timeseries ts = volume(List.of(), Metrics.Granularity.HOUR, Instant.parse("2026-10-01T00:00:00Z"),
                Instant.parse("2026-10-01T03:00:00Z"), FINAL);
        assertEquals(List.of("2026-09-30T17:00:00", "2026-09-30T18:00:00", "2026-09-30T19:00:00", "2026-09-30T20:00:00",
                "2026-09-30T21:00:00", "2026-09-30T22:00:00"), List.copyOf(counts(ts).keySet()));
        assertEquals(0, ts.buckets().stream().mapToInt(Metrics.Bucket::calls).sum());
    }

    @Test
    void aRangeEndingJustAfterTheLastCallDoesNotInventAFutureLocalDay() {
        // The last call is 2026-10-30T02:22:51Z, still the evening of 10-29 in every office. A range ending one second
        // later must not add a 2026-10-30 bucket just because the UTC date has rolled over.
        List<CallState> calls = List.of(call("1", "ny", "2026-10-29T16:00:00Z"), call("2", "la", "2026-10-30T02:22:51Z"));
        Metrics.Timeseries ts = volume(calls, Metrics.Granularity.DAY, null, Instant.parse("2026-10-30T02:22:52Z"), FINAL);
        assertEquals(List.of("2026-10-29"), List.copyOf(counts(ts).keySet()));
    }

    @Test
    void aRangeStartingJustBeforeTheFirstCallDoesNotInventAnEarlierLocalDay() {
        List<CallState> calls = List.of(call("1", "la", "2026-09-01T00:39:12Z"));
        Metrics.Timeseries ts = volume(calls, Metrics.Granularity.DAY, Instant.parse("2026-09-01T00:39:12Z"), null, FINAL);
        assertEquals(List.of("2026-08-31"), List.copyOf(counts(ts).keySet()));
    }

    @Test
    void aRangeStartingLongBeforeTheDataDoesNotZeroFillIntoThePast() {
        List<CallState> calls = List.of(call("1", "ny", "2026-09-05T14:00:00Z"));
        Metrics.Timeseries ts = volume(calls, Metrics.Granularity.HOUR, Instant.parse("2000-01-01T00:00:00Z"), null, FINAL);
        assertTrue(ts.buckets().size() < 200, "a range edge before the first call must not add years of empty hours");
        assertEquals("2026-08-31T17:00:00", ts.buckets().get(0).start()); // the first call's start, in the westernmost office
    }

    @Test
    void aRangeEndingLongAfterTheClockDoesNotZeroFillIntoTheFuture() {
        List<CallState> calls = List.of(call("1", "ny", "2026-10-30T14:00:00Z"));
        Metrics.Timeseries ts = volume(calls, Metrics.Granularity.DAY, null, Instant.parse("2999-12-31T00:00:00Z"), FINAL);
        assertEquals("2026-11-01", ts.buckets().get(ts.buckets().size() - 1).start()); // the clock's local day, not year 2999
    }

    @Test
    void aRangeEntirelyOutsideTheDataHasNoBuckets() {
        assertTrue(volume(List.of(), Metrics.Granularity.DAY, Instant.parse("2000-01-01T00:00:00Z"),
                Instant.parse("2000-02-01T00:00:00Z"), FINAL).buckets().isEmpty());
    }

    @Test
    void anEmptyRangeHasNoBuckets() {
        Instant t = Instant.parse("2026-10-01T00:00:00Z");
        assertTrue(volume(List.of(), Metrics.Granularity.HOUR, t, t, FINAL).buckets().isEmpty());
    }

    @Test
    void noCallsAndNoRangeGivesNoBuckets() {
        assertTrue(volume(List.of(), Metrics.Granularity.DAY, null, null, FINAL).buckets().isEmpty());
    }

    @Test
    void bucketSumAlwaysEqualsTheCallCount() {
        List<CallState> calls = List.of(call("1", "ny", "2026-09-05T14:00:00Z"), call("2", "la", "2026-09-05T14:00:00Z"),
                call("3", "den", "2026-09-20T03:59:59Z"), call("4", "phx", "2026-10-31T23:00:00Z"),
                call("5", "chi", "2026-10-10T00:00:00Z"));
        for (Metrics.Granularity g : Metrics.Granularity.values()) {
            assertEquals(5, volume(calls, g, null, null, FINAL).buckets().stream().mapToInt(Metrics.Bucket::calls).sum());
        }
    }

    @Test
    void partialBucketRule() {
        // First call of the data is 2026-09-01T00:39:12Z, which is still 08-31 in every US zone.
        List<CallState> calls = List.of(call("1", "la", "2026-09-01T00:39:12Z"), call("2", "ny", "2026-09-01T15:00:00Z"),
                call("3", "ny", "2026-10-29T16:00:00Z"), call("4", "la", "2026-10-30T02:22:51Z"));
        Map<String, Boolean> partial = new LinkedHashMap<>();
        volume(calls, Metrics.Granularity.DAY, null, null, FINAL).buckets().forEach(b -> partial.put(b.start(), b.partial()));
        assertTrue(partial.get("2026-08-31"), "starts before the first call in some zone");
        assertFalse(partial.get("2026-09-01"));
        assertFalse(partial.get("2026-10-29"), "ends before the last update in every zone");
    }

    @Test
    void aBucketCutByTheStartOfTheRangeIsPartial() {
        // Last 7 days at the end of the data: the range starts at 2026-10-23T02:22:51Z. Local day 10-22 is mostly before
        // that in the western offices, so it is cut; 10-24 is whole.
        List<CallState> calls = List.of(call("1", "la", "2026-10-23T02:30:00Z"), call("2", "ny", "2026-10-24T16:00:00Z"));
        Map<String, Boolean> partial = new LinkedHashMap<>();
        volume(calls, Metrics.Granularity.DAY, Instant.parse("2026-10-23T02:22:51Z"), Instant.parse("2026-10-30T02:22:52Z"), FINAL)
                .buckets().forEach(b -> partial.put(b.start(), b.partial()));
        assertTrue(partial.get("2026-10-22"));
        assertFalse(partial.get("2026-10-24"));
    }

    @Test
    void aBucketCutByTheEndOfTheRangeInsideTheDataIsPartial() {
        // The range ends at midnight UTC on 10-08, which is still the afternoon of 10-07 in the western offices.
        List<CallState> calls = List.of(call("1", "ny", "2026-10-06T16:00:00Z"), call("2", "ny", "2026-10-07T16:00:00Z"));
        Map<String, Boolean> partial = new LinkedHashMap<>();
        volume(calls, Metrics.Granularity.DAY, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-10-08T00:00:00Z"), FINAL)
                .buckets().forEach(b -> partial.put(b.start(), b.partial()));
        assertFalse(partial.get("2026-10-06"));
        assertTrue(partial.get("2026-10-07"));
    }

    @Test
    void aRangeEndingJustPastTheLastCallDoesNotCutTheFinalDay() {
        // All time sends "last call + 1 s" as its end. Nothing exists after that, so it is not a cut.
        List<CallState> calls = List.of(call("1", "ny", "2026-10-29T16:00:00Z"), call("2", "la", "2026-10-30T02:22:51Z"));
        Map<String, Boolean> partial = new LinkedHashMap<>();
        volume(calls, Metrics.Granularity.DAY, null, DATA_END.plusSeconds(1), FINAL).buckets().forEach(b -> partial.put(b.start(), b.partial()));
        assertFalse(partial.get("2026-10-29"));
    }

    @Test
    void theCutBoundaryIsExactlyTheLastCallsStart() {
        List<CallState> calls = List.of(call("1", "ny", "2026-10-29T16:00:00Z"));
        // "to" is exclusive: a range ending exactly at the last call's start leaves that call out, so it cuts the day.
        assertTrue(volume(calls, Metrics.Granularity.DAY, null, DATA_END, FINAL).buckets().get(0).partial());
        // One second later the range includes the last call and nothing exists beyond it: not a cut.
        assertFalse(volume(calls, Metrics.Granularity.DAY, null, DATA_END.plusSeconds(1), FINAL).buckets().get(0).partial());
    }

    @Test
    void aRangeStartingBeforeTheFirstCallIsNotACutOfItsOwn() {
        List<CallState> calls = List.of(call("1", "ny", "2026-09-02T16:00:00Z"));
        Metrics.Bucket b = volume(calls, Metrics.Granularity.DAY, Instant.parse("2026-08-01T00:00:00Z"), null, FINAL).buckets().get(0);
        assertEquals("2026-08-31", b.start()); // before the first call, so partial by the existing rule
        Metrics.Bucket sep2 = volume(calls, Metrics.Granularity.DAY, Instant.parse("2026-08-01T00:00:00Z"), null, FINAL)
                .buckets().stream().filter(x -> x.start().equals("2026-09-02")).findFirst().orElseThrow();
        assertFalse(sep2.partial());
    }

    @Test
    void theDayContainingTheClockIsPartialWhileReplaying() {
        List<CallState> calls = List.of(call("1", "ny", "2026-10-09T15:00:00Z"), call("2", "ny", "2026-10-10T15:00:00Z"));
        Instant asOf = Instant.parse("2026-10-10T16:00:00Z");
        Map<String, Boolean> partial = new LinkedHashMap<>();
        volume(calls, Metrics.Granularity.DAY, null, null, asOf).buckets().forEach(b -> partial.put(b.start(), b.partial()));
        assertFalse(partial.get("2026-10-09"));
        assertTrue(partial.get("2026-10-10"));
    }

    @Test
    void aBucketIsPartialWhenAnyZoneIsStillOpenEvenIfOthersHaveFinished() {
        // Clock at 05:30Z on 10-10. Local day 10-09 ended at 04:00Z in New York and 05:00Z in Chicago (finished), but at
        // 06:00Z in Denver and 07:00Z in Phoenix and Los Angeles (still open). One open zone is enough.
        List<CallState> calls = List.of(call("1", "ny", "2026-10-09T15:00:00Z"));
        Metrics.Bucket day = volume(calls, Metrics.Granularity.DAY, null, null, Instant.parse("2026-10-10T05:30:00Z")).buckets().get(0);
        assertEquals("2026-10-09", day.start());
        assertTrue(day.partial());
        // Once every zone has finished the day, it is complete.
        assertFalse(volume(calls, Metrics.Granularity.DAY, null, null, Instant.parse("2026-10-10T07:00:00Z")).buckets().get(0).partial());
    }

    @Test
    void aBucketIsPartialWhenOnlyTheEasternZoneStartsBeforeTheFirstCall() {
        // First call 2026-09-01T00:39:12Z. Local hour 2026-08-31T20:00 starts at 00:00Z in New York (before the first call)
        // but at 03:00Z in Los Angeles (after it).
        List<CallState> calls = List.of(call("1", "la", "2026-09-01T03:10:00Z"));
        Metrics.Bucket hour = volume(calls, Metrics.Granularity.HOUR, null, null, FINAL).buckets().get(0);
        assertEquals("2026-08-31T20:00:00", hour.start());
        assertTrue(hour.partial());
    }

    @Test
    void anHourEndingExactlyAtTheClockIsNotPartialButOneSecondEarlierIs() {
        // Local 10:00 to 11:00 in October ends at 15Z (New York), 16Z (Chicago), 17Z (Denver), 18Z (Phoenix, Los Angeles).
        List<CallState> calls = List.of(call("1", "phx", "2026-10-10T17:30:00Z"));
        Metrics.Bucket atClock = volume(calls, Metrics.Granularity.HOUR, null, null, Instant.parse("2026-10-10T18:00:00Z")).buckets().get(0);
        assertEquals("2026-10-10T10:00:00", atClock.start());
        assertFalse(atClock.partial());
        Metrics.Bucket justBefore = volume(calls, Metrics.Granularity.HOUR, null, null, Instant.parse("2026-10-10T17:59:59Z")).buckets().get(0);
        assertTrue(justBefore.partial());
    }
}
