import { describe, expect, it } from "vitest";
import {
  clockReducer, formatClockLabel, indexToMs, initClock, msToIndex, parsePickerValue, scrubMax, SCRUB_STEP_MS, toPickerValue,
} from "../src/clock";

const MIN = Date.parse("2026-09-01T00:39:37Z");
const MAX = Date.parse("2026-11-01T13:33:15Z");
const HOUR = 3_600_000;

describe("clock reducer", () => {
  it("starts paused at the latest instant (FINAL), speed 6h/s (AC-08.1)", () => {
    const s = initClock(MIN, MAX);
    expect(s.asOfMs).toBe(MAX);
    expect(s.playing).toBe(false);
    expect(s.speed).toBe("6h");
  });

  it("advances data time by speed hours per real second", () => {
    let s = clockReducer(initClock(MIN, MAX), { type: "seek", ms: MIN });
    s = clockReducer(s, { type: "play" });
    s = clockReducer(s, { type: "advance", elapsedMs: 1000 });
    expect(s.asOfMs).toBe(MIN + 6 * HOUR);
    s = clockReducer(s, { type: "setSpeed", speed: "24h" });
    s = clockReducer(s, { type: "advance", elapsedMs: 500 });
    expect(s.asOfMs).toBe(MIN + 6 * HOUR + 12 * HOUR);
  });

  it("pauseFreezesTicks: a tick while paused changes nothing (AC-08.3)", () => {
    let s = clockReducer(initClock(MIN, MAX), { type: "seek", ms: MIN + 10 * HOUR });
    s = clockReducer(s, { type: "play" });
    s = clockReducer(s, { type: "advance", elapsedMs: 1000 });
    s = clockReducer(s, { type: "pause" });
    const frozen = s.asOfMs;
    expect(clockReducer(s, { type: "advance", elapsedMs: 5000 }).asOfMs).toBe(frozen);
  });

  it("resumeContinues from the paused instant (AC-08.3)", () => {
    let s = clockReducer(initClock(MIN, MAX), { type: "seek", ms: MIN + 10 * HOUR });
    s = clockReducer(s, { type: "play" });
    s = clockReducer(s, { type: "advance", elapsedMs: 1000 });
    s = clockReducer(s, { type: "pause" });
    const pausedAt = s.asOfMs;
    s = clockReducer(s, { type: "play" });
    expect(s.asOfMs).toBe(pausedAt);
    s = clockReducer(s, { type: "advance", elapsedMs: 1000 });
    expect(s.asOfMs).toBe(pausedAt + 6 * HOUR);
  });

  it("stops at the end instead of overshooting, and pauses itself", () => {
    let s = clockReducer(initClock(MIN, MAX), { type: "seek", ms: MAX - HOUR });
    s = clockReducer(s, { type: "play" });
    s = clockReducer(s, { type: "advance", elapsedMs: 10_000 });
    expect(s.asOfMs).toBe(MAX);
    expect(s.playing).toBe(false);
  });

  it("pressing play at the end replays from the start", () => {
    const s = clockReducer(initClock(MIN, MAX), { type: "play" });
    expect(s.asOfMs).toBe(MIN);
    expect(s.playing).toBe(true);
  });

  it("keeps the instant on whole seconds even for a non-round elapsed time", () => {
    let s = clockReducer(initClock(MIN, MAX), { type: "seek", ms: MIN });
    s = clockReducer(s, { type: "play" });
    s = clockReducer(s, { type: "advance", elapsedMs: 312.7 });
    expect(s.asOfMs % 1000).toBe(0);
    expect(s.asOfMs).toBeGreaterThan(MIN);
  });

  it("caps one tick at one real second, so a stalled tab or slow response cannot skip the data", () => {
    let s = clockReducer(initClock(MIN, MAX), { type: "seek", ms: MIN });
    s = clockReducer(s, { type: "play" });
    s = clockReducer(s, { type: "advance", elapsedMs: 60_000 });
    expect(s.asOfMs).toBe(MIN + 6 * HOUR);
  });

  it("ignores negative or non-finite elapsed time", () => {
    let s = clockReducer(initClock(MIN, MAX), { type: "seek", ms: MIN + HOUR });
    s = clockReducer(s, { type: "play" });
    for (const bad of [-500, NaN, Infinity]) {
      expect(clockReducer(s, { type: "advance", elapsedMs: bad }).asOfMs).toBe(MIN + HOUR);
    }
  });

  it("seek clamps into [min, max]", () => {
    expect(clockReducer(initClock(MIN, MAX), { type: "seek", ms: MIN - HOUR }).asOfMs).toBe(MIN);
    expect(clockReducer(initClock(MIN, MAX), { type: "seek", ms: MAX + HOUR }).asOfMs).toBe(MAX);
  });
});

describe("formatClockLabel", () => {
  it("is human-readable in UTC with the weekday and no raw ISO text", () => {
    expect(formatClockLabel(MAX)).toBe("Sun 1 Nov 2026, 13:33 UTC");
    expect(formatClockLabel(Date.parse("2026-10-10T18:55:34Z"))).toBe("Sat 10 Oct 2026, 18:55 UTC");
    expect(formatClockLabel(MIN)).toBe("Tue 1 Sep 2026, 00:39 UTC");
  });
  it("pads the time but not the day, and shows midnight as 00:00 (never 24:00)", () => {
    expect(formatClockLabel(Date.parse("2026-10-10T07:05:00Z"))).toBe("Sat 10 Oct 2026, 07:05 UTC");
    expect(formatClockLabel(Date.parse("2026-10-11T00:00:00Z"))).toBe("Sun 11 Oct 2026, 00:00 UTC");
  });
  it("can show seconds when exactness matters", () => {
    expect(formatClockLabel(MAX, true)).toBe("Sun 1 Nov 2026, 13:33:15 UTC");
  });
  it("reads the UTC clock, whatever the browser's zone is", () => {
    // 23:30 UTC on Oct 10 is already Oct 11 in Asia; the label must keep the UTC date.
    expect(formatClockLabel(Date.parse("2026-10-10T23:30:00Z"))).toBe("Sat 10 Oct 2026, 23:30 UTC");
  });
});

describe("date and time picker (AC-08.4)", () => {
  it("toPickerValue shows the clock to the minute, in UTC, in the form the input expects", () => {
    expect(toPickerValue(MAX)).toBe("2026-11-01T13:33");
    expect(toPickerValue(Date.parse("2026-10-10T18:55:59Z"))).toBe("2026-10-10T18:55");
    expect(toPickerValue(Date.parse("2026-10-11T00:00:00Z"))).toBe("2026-10-11T00:00");
  });
  it("accepts an in-range value and reads it as UTC", () => {
    expect(parsePickerValue("2026-10-10T18:55", MIN, MAX)).toEqual({ ok: true, ms: Date.parse("2026-10-10T18:55:00Z") });
    expect(parsePickerValue("2026-10-10T18:56", MIN, MAX)).toEqual({ ok: true, ms: Date.parse("2026-10-10T18:56:00Z") });
  });
  it("pickerOutsideRangeIsRejectedWithMessage: names the earliest and latest instants", () => {
    for (const out of ["2026-08-01T00:00", "2026-12-01T00:00"]) {
      const r = parsePickerValue(out, MIN, MAX);
      expect(r.ok).toBe(false);
      if (!r.ok) {
        expect(r.message).toContain("Tue 1 Sep 2026, 00:39:37 UTC");
        expect(r.message).toContain("Sun 1 Nov 2026, 13:33:15 UTC");
      }
    }
  });
  it("the last whole minute of the data is accepted and the next one is not", () => {
    expect(parsePickerValue("2026-11-01T13:33", MIN, MAX).ok).toBe(true);
    expect(parsePickerValue("2026-11-01T13:34", MIN, MAX).ok).toBe(false);
  });
  it("minute precision at the start: 00:39 is before the first update (00:39:37), 00:40 is after", () => {
    expect(parsePickerValue("2026-09-01T00:39", MIN, MAX).ok).toBe(false);
    expect(parsePickerValue("2026-09-01T00:40", MIN, MAX).ok).toBe(true);
  });
  it("rejects an empty or unreadable value with a message instead of moving the clock", () => {
    for (const bad of ["", "garbage", "2026-13-01T00:00", "2026-09-31T00:00"]) {
      expect(parsePickerValue(bad, MIN, MAX).ok, bad).toBe(false);
    }
  });
});

describe("scrubber", () => {
  it("steps by one hour", () => {
    expect(SCRUB_STEP_MS).toBe(HOUR);
    expect(indexToMs(0, MIN, MAX)).toBe(MIN);
    expect(indexToMs(5, MIN, MAX)).toBe(MIN + 5 * HOUR);
  });
  it("its end snaps to clock.max", () => {
    expect(indexToMs(scrubMax(MIN, MAX), MIN, MAX)).toBe(MAX);
  });
  it("rounds to the nearest step at the half-step boundary", () => {
    expect(msToIndex(MIN + 2.5 * HOUR - 1, MIN, MAX)).toBe(2);
    expect(msToIndex(MIN + 2.5 * HOUR, MIN, MAX)).toBe(3);
  });
  it("maps an instant back to the nearest step; max maps to the last step", () => {
    expect(msToIndex(MAX, MIN, MAX)).toBe(scrubMax(MIN, MAX));
    expect(msToIndex(MIN + 3 * HOUR + 10 * 60_000, MIN, MAX)).toBe(3);
  });
});
