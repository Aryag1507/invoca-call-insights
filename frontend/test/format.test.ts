import { describe, expect, it } from "vitest";
import { KPI_LABELS, formatCount, formatMoney, formatPercent, OUTCOME_LABELS } from "../src/format";

describe("formatters", () => {
  it("formats counts with thousands separators", () => {
    expect(formatCount(5000)).toBe("5,000");
  });
  it("formats rates as one-decimal percentages", () => {
    expect(formatPercent(0.789)).toBe("78.9%");
    expect(formatPercent(0.2408)).toBe("24.1%");
    expect(formatPercent(0.4568)).toBe("45.7%");
  });
  it("shows n/a for a missing rate, never 0%", () => {
    expect(formatPercent(null)).toBe("n/a");
  });
  it("formats whole-dollar money", () => {
    expect(formatMoney(432894)).toBe("$432,894");
    expect(formatMoney(null)).toBe("n/a");
  });
});

describe("labels", () => {
  it("labels revenue as booked revenue (AC-04.1)", () => {
    expect(KPI_LABELS.bookedRevenue).toBe("Booked revenue");
  });
  it("names all six outcome states, pending included", () => {
    expect(Object.keys(OUTCOME_LABELS)).toEqual([
      "booked", "qualified_lead", "not_qualified", "missed", "voicemail", "pending",
    ]);
  });
});
