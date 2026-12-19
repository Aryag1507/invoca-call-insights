import { describe, expect, it } from "vitest";
import {
  clockReducer, formatInstant, indexToMs, initClock, msToIndex, parseTypedAsOf, scrubMax, SCRUB_STEP_MS,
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

describe("typed asOf (AC-08.4)", () => {
  it("accepts an exact instant inside the range", () => {
    expect(parseTypedAsOf("2026-10-08T00:00:00Z", MIN, MAX)).toEqual({ ok: true, ms: Date.parse("2026-10-08T00:00:00Z") });
  });
  it("accepts the exact bounds", () => {
    expect(parseTypedAsOf("2026-11-01T13:33:15Z", MIN, MAX).ok).toBe(true);
    expect(parseTypedAsOf("2026-09-01T00:39:37Z", MIN, MAX).ok).toBe(true);
  });
  it("typedAsOfOutsideRangeIsRejectedWithMessage", () => {
    const before = parseTypedAsOf("2026-08-01T00:00:00Z", MIN, MAX);
    const after = parseTypedAsOf("2026-12-01T00:00:00Z", MIN, MAX);
    for (const r of [before, after]) {
      expect(r.ok).toBe(false);
      if (!r.ok) {
        expect(r.message).toContain("2026-09-01T00:39:37Z");
        expect(r.message).toContain("2026-11-01T13:33:15Z");
      }
    }
  });
  it("rejects garbage and zone-less times with a message", () => {
    for (const bad of ["", "garbage", "2026-10-08", "2026-10-08T00:00:00"]) {
      const r = parseTypedAsOf(bad, MIN, MAX);
      expect(r.ok).toBe(false);
      if (!r.ok) expect(r.message).toMatch(/ISO/);
    }
  });
  it("rejects trailing junk after the zone", () => {
    expect(parseTypedAsOf("2026-10-08T00:00:00Zjunk", MIN, MAX).ok).toBe(false);
  });
  it("rejects a date that does not exist instead of rolling it over", () => {
    for (const bad of ["2026-09-31T00:00:00Z", "2026-10-08T24:00:00Z", "2026-10-08T00:60:00Z", "2026-02-30T00:00:00Z"]) {
      expect(parseTypedAsOf(bad, MIN, MAX).ok, bad).toBe(false);
    }
  });
  it("accepts lowercase t and z", () => {
    expect(parseTypedAsOf("2026-10-08t00:00:00z", MIN, MAX)).toEqual({ ok: true, ms: Date.parse("2026-10-08T00:00:00Z") });
  });
  it("accepts an explicit offset and normalises to the same instant", () => {
    const r = parseTypedAsOf("2026-10-08T02:00:00+02:00", MIN, MAX);
    expect(r).toEqual({ ok: true, ms: Date.parse("2026-10-08T00:00:00Z") });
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

describe("formatInstant", () => {
  it("prints ISO UTC without milliseconds", () => {
    expect(formatInstant(MAX)).toBe("2026-11-01T13:33:15Z");
  });
});
