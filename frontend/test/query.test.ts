import { describe, expect, it } from "vitest";
import { buildQuery, customRange, defaultGranularity, presetRange, type FilterState } from "../src/query";

const DAY = 86_400_000;
const DATA_START = Date.parse("2026-09-01T00:39:12Z");
const DATA_END = Date.parse("2026-10-30T02:22:51Z");
const FINAL = Date.parse("2026-11-01T13:33:15Z");
const none: FilterState = { range: "all", customFrom: "", customTo: "", channel: "", campaign: "", outcome: "" };

describe("presetRange", () => {
  it("presetLast7DaysAnchorsToMinAsOfDataEnd: after the data ends it anchors to the last call", () => {
    const r = presetRange("last7", FINAL, DATA_START, DATA_END);
    expect(r).toEqual({ from: DATA_END - 7 * DAY, to: DATA_END + 1000 });
  });

  it("anchors to the clock while the clock is still inside the data, so scrubbing moves the window", () => {
    const asOf = Date.parse("2026-10-08T00:00:00Z");
    expect(presetRange("last7", asOf, DATA_START, DATA_END)).toEqual({ from: asOf - 7 * DAY, to: asOf + 1000 });
  });

  it("last7NeverStartsBeforeTheFirstCall: early in the replay the window is only as long as the data so far", () => {
    const early = DATA_START + 2.5 * DAY; // 2.5 days of data exist, so a 7-day lookback would start before the first call
    expect(presetRange("last7", early, DATA_START, DATA_END)).toEqual({ from: DATA_START, to: early + 1000 });
    // At the very first instant the window is a few seconds long, not a week.
    const first = DATA_START + 25_000;
    expect(presetRange("last7", first, DATA_START, DATA_END).from).toBe(DATA_START);
  });

  it("the lookback is used as soon as it no longer reaches before the first call", () => {
    expect(presetRange("last7", DATA_START + 7 * DAY, DATA_START, DATA_END).from).toBe(DATA_START); // exactly 7 days: same instant
    const later = DATA_START + 7 * DAY + 60_000;
    expect(presetRange("last7", later, DATA_START, DATA_END).from).toBe(later - 7 * DAY);
    expect(later - 7 * DAY).toBeGreaterThan(DATA_START);
  });

  it("All time sends no from and a to just past the anchor", () => {
    expect(presetRange("all", FINAL, DATA_START, DATA_END)).toEqual({ from: null, to: DATA_END + 1000 });
  });
});

describe("customRange", () => {
  it("reads dates as UTC days, with the end date inclusive (the request's end is the next midnight)", () => {
    expect(customRange("2026-10-01", "2026-10-07", DATA_START)).toEqual({
      ok: true, range: { from: Date.parse("2026-10-01T00:00:00Z"), to: Date.parse("2026-10-08T00:00:00Z") },
    });
  });
  it("an empty field is unbounded on that side", () => {
    expect(customRange("2026-10-01", "", DATA_START)).toEqual({ ok: true, range: { from: Date.parse("2026-10-01T00:00:00Z"), to: null } });
    expect(customRange("", "", DATA_START)).toEqual({ ok: true, range: { from: null, to: null } });
  });
  it("rejects a start after the end with a message", () => {
    const r = customRange("2026-10-08", "2026-10-01", DATA_START);
    expect(r.ok).toBe(false);
    if (!r.ok) expect(r.message).toMatch(/on or before/i);
  });
  it("one day is a valid range", () => {
    expect(customRange("2026-10-05", "2026-10-05", DATA_START)).toEqual({
      ok: true, range: { from: Date.parse("2026-10-05T00:00:00Z"), to: Date.parse("2026-10-06T00:00:00Z") },
    });
  });
  it("customRangeNeverStartsBeforeTheFirstCall: an earlier start is moved up to it", () => {
    expect(customRange("2026-08-01", "2026-09-10", DATA_START)).toEqual({
      ok: true, range: { from: DATA_START, to: Date.parse("2026-09-11T00:00:00Z") },
    });
    // The first call's own day starts at midnight, before the call: that is also moved up.
    expect(customRange("2026-09-01", "2026-09-10", DATA_START)).toMatchObject({ ok: true, range: { from: DATA_START } });
    // A start after the first call is left alone.
    expect(customRange("2026-09-02", "2026-09-10", DATA_START)).toMatchObject({ ok: true, range: { from: Date.parse("2026-09-02T00:00:00Z") } });
  });
  it("a range that ends before the first call is valid and empty (start equals end), never start after end", () => {
    const r = customRange("2026-08-01", "2026-08-05", DATA_START);
    expect(r.ok).toBe(true);
    if (r.ok) {
      expect(r.range.to).toBe(Date.parse("2026-08-06T00:00:00Z"));
      expect(r.range.from).toBe(r.range.to);
    }
  });
});

describe("buildQuery", () => {
  const range = { from: Date.parse("2026-10-01T00:00:00Z"), to: Date.parse("2026-10-08T00:00:00Z") };

  it("always sends the clock instant and the granularity", () => {
    expect(buildQuery(FINAL, { from: null, to: null }, none, "hour"))
      .toBe("asOf=2026-11-01T13%3A33%3A15Z&granularity=hour");
  });

  it("sends the range and every active filter, and omits the empty ones", () => {
    const q = new URLSearchParams(buildQuery(FINAL, range, { ...none, channel: "paid_search", outcome: "booked" }, "day"));
    expect(q.get("from")).toBe("2026-10-01T00:00:00Z");
    expect(q.get("to")).toBe("2026-10-08T00:00:00Z");
    expect(q.get("channel")).toBe("paid_search");
    expect(q.get("outcome")).toBe("booked");
    expect(q.has("campaign")).toBe(false);
    expect(q.get("granularity")).toBe("day");
  });

  it("Unattributed and pending are ordinary filter values", () => {
    const q = new URLSearchParams(buildQuery(FINAL, { from: null, to: null }, { ...none, campaign: "unattributed", outcome: "pending" }, "hour"));
    expect(q.get("campaign")).toBe("unattributed");
    expect(q.get("outcome")).toBe("pending");
  });
});

describe("defaultGranularity", () => {
  it("hourly for a short range, daily for a long or open-ended one", () => {
    const start = Date.parse("2026-10-01T00:00:00Z");
    expect(defaultGranularity({ from: start, to: start + 7 * DAY })).toBe("hour");
    expect(defaultGranularity({ from: start, to: start + 14 * DAY })).toBe("hour");
    expect(defaultGranularity({ from: start, to: start + 14 * DAY + 1000 })).toBe("day");
    expect(defaultGranularity({ from: null, to: start })).toBe("day");
    expect(defaultGranularity({ from: start, to: null })).toBe("day");
    expect(defaultGranularity({ from: null, to: null })).toBe("day");
  });
});
