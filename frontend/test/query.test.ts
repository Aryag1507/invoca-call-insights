import { describe, expect, it } from "vitest";
import { buildQuery, customRange, defaultGranularity, presetRange, type FilterState } from "../src/query";

const DAY = 86_400_000;
const DATA_END = Date.parse("2026-10-30T02:22:51Z");
const FINAL = Date.parse("2026-11-01T13:33:15Z");
const none: FilterState = { range: "all", customFrom: "", customTo: "", channel: "", campaign: "", outcome: "" };

describe("presetRange", () => {
  it("presetLast7DaysAnchorsToMinAsOfDataEnd: after the data ends it anchors to the last call", () => {
    const r = presetRange("last7", FINAL, DATA_END);
    expect(r).toEqual({ from: DATA_END - 7 * DAY, to: DATA_END + 1000 });
  });

  it("anchors to the clock while the clock is still inside the data, so scrubbing moves the window", () => {
    const asOf = Date.parse("2026-10-08T00:00:00Z");
    expect(presetRange("last7", asOf, DATA_END)).toEqual({ from: asOf - 7 * DAY, to: asOf + 1000 });
  });

  it("All time sends no from and a to just past the anchor", () => {
    expect(presetRange("all", FINAL, DATA_END)).toEqual({ from: null, to: DATA_END + 1000 });
  });
});

describe("customRange", () => {
  it("reads dates as UTC days, with the end date inclusive (the request's end is the next midnight)", () => {
    expect(customRange("2026-10-01", "2026-10-07")).toEqual({
      ok: true, range: { from: Date.parse("2026-10-01T00:00:00Z"), to: Date.parse("2026-10-08T00:00:00Z") },
    });
  });
  it("an empty field is unbounded on that side", () => {
    expect(customRange("2026-10-01", "")).toEqual({ ok: true, range: { from: Date.parse("2026-10-01T00:00:00Z"), to: null } });
    expect(customRange("", "")).toEqual({ ok: true, range: { from: null, to: null } });
  });
  it("rejects a start after the end with a message", () => {
    const r = customRange("2026-10-08", "2026-10-01");
    expect(r.ok).toBe(false);
    if (!r.ok) expect(r.message).toMatch(/before/i);
  });
  it("one day is a valid range", () => {
    expect(customRange("2026-10-05", "2026-10-05")).toEqual({
      ok: true, range: { from: Date.parse("2026-10-05T00:00:00Z"), to: Date.parse("2026-10-06T00:00:00Z") },
    });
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
