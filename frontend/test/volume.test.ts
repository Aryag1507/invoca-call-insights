import { describe, expect, it } from "vitest";
import type { Timeseries } from "../src/api";
import { bucketLabel, toChartData } from "../src/volume";

describe("bucketLabel", () => {
  it("labels an hour bucket with the local hour", () => {
    expect(bucketLabel("2026-10-01T07:00:00", "hour")).toBe("Oct 1, 7 AM");
    expect(bucketLabel("2026-10-01T00:00:00", "hour")).toBe("Oct 1, 12 AM");
    expect(bucketLabel("2026-10-01T13:00:00", "hour")).toBe("Oct 1, 1 PM");
  });
  it("labels a day bucket with the local date", () => {
    expect(bucketLabel("2026-08-31", "day")).toBe("Aug 31");
  });
  it("does not shift the date through the browser's time zone", () => {
    // These are wall-clock labels; they must read the same wherever the browser is.
    expect(bucketLabel("2026-11-01T01:00:00", "hour")).toBe("Nov 1, 1 AM");
  });
});

describe("toChartData", () => {
  const ts: Timeseries = { granularity: "day", buckets: [
    { start: "2026-08-31", calls: 5, partial: true },
    { start: "2026-09-01", calls: 0, partial: false },
  ] };

  it("keeps every bucket, including zero ones, and flags the partial ones", () => {
    expect(toChartData(ts)).toEqual([
      { start: "2026-08-31", label: "Aug 31", calls: 5, partial: true },
      { start: "2026-09-01", label: "Sep 1", calls: 0, partial: false },
    ]);
  });
  it("the chart's total equals the sum of the buckets", () => {
    expect(toChartData(ts).reduce((n, b) => n + b.calls, 0)).toBe(5);
  });
});
