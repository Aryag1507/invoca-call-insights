import { describe, expect, it } from "vitest";
import { KPI_LABELS, formatCount, formatDuration, formatLocalTime, formatMoney, formatMoneyExact, formatPercent, formatRoas, formatSpend, OUTCOME_LABELS } from "../src/format";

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

describe("formatLocalTime", () => {
  it("formatsEventTimeInOfficeZone: the same instant reads differently in each office", () => {
    const t = "2026-10-10T18:55:34Z";
    expect(formatLocalTime(t, "America/New_York")).toBe("Oct 10, 2:55:34 PM EDT");
    expect(formatLocalTime(t, "America/Denver")).toBe("Oct 10, 12:55:34 PM MDT");
    expect(formatLocalTime(t, "America/Phoenix")).toBe("Oct 10, 11:55:34 AM MST"); // no daylight time
    expect(formatLocalTime(t, "America/Los_Angeles")).toBe("Oct 10, 11:55:34 AM PDT");
  });
  it("rolls the date over in the office's own zone", () => {
    expect(formatLocalTime("2026-10-30T02:22:51Z", "America/Los_Angeles")).toBe("Oct 29, 7:22:51 PM PDT");
  });
  it("handles midnight and noon as 12", () => {
    expect(formatLocalTime("2026-10-10T07:00:00Z", "America/Los_Angeles")).toBe("Oct 10, 12:00:00 AM PDT");
    expect(formatLocalTime("2026-10-10T19:00:00Z", "America/Los_Angeles")).toBe("Oct 10, 12:00:00 PM PDT");
  });
  it("shows standard time after the clocks go back", () => {
    expect(formatLocalTime("2026-11-01T13:33:15Z", "America/New_York")).toBe("Nov 1, 8:33:15 AM EST");
  });
});

describe("formatLocalTime with bad input", () => {
  it("falls back to the raw text instead of throwing", () => {
    expect(formatLocalTime("2026-10-10T18:55:34Z", "US/Nowhere")).toBe("2026-10-10T18:55:34Z");
    expect(formatLocalTime("garbage", "America/Denver")).toBe("garbage");
  });
});

describe("formatDuration", () => {
  it("shows minutes and seconds", () => {
    expect(formatDuration(97)).toBe("1m 37s");
    expect(formatDuration(1633)).toBe("27m 13s");
  });
  it("shows only seconds under a minute", () => {
    expect(formatDuration(5)).toBe("5s");
    expect(formatDuration(59)).toBe("59s");
  });
  it("a minute and one second is not rounded down", () => {
    expect(formatDuration(61)).toBe("1m 1s");
    expect(formatDuration(60)).toBe("1m");
  });
  it("shows whole minutes without a seconds part", () => {
    expect(formatDuration(120)).toBe("2m");
  });
});

describe("efficiency formats", () => {
  it("formatMoneyExact keeps the cents, because a cost per booking of $34.78 must not read $35", () => {
    expect(formatMoneyExact(34.78)).toBe("$34.78");
    expect(formatMoneyExact(257.14)).toBe("$257.14");
    expect(formatMoneyExact(1200)).toBe("$1,200.00");
    expect(formatMoneyExact(null)).toBe("n/a");
  });
  it("formatRoas shows two decimals and an x, or n/a", () => {
    expect(formatRoas(9.863)).toBe("9.86x");
    expect(formatRoas(1.37)).toBe("1.37x");
    expect(formatRoas(1.7)).toBe("1.70x");
    expect(formatRoas(null)).toBe("n/a");
  });
});

describe("formatSpend", () => {
  it("is n/a for no spend and whole dollars from a dollar up", () => {
    expect(formatSpend(0)).toBe("n/a");
    expect(formatSpend(1)).toBe("$1");
    expect(formatSpend(2400)).toBe("$2,400");
    expect(formatSpend(57890.55)).toBe("$57,891");
  });
  it("keeps the cents below a dollar, so a small real spend never reads as $0", () => {
    expect(formatSpend(0.28)).toBe("$0.28");
    expect(formatSpend(0.03)).toBe("$0.03");
    expect(formatSpend(0.99)).toBe("$0.99");
  });
});

describe("efficiency rounding", () => {
  it("formatMoneyExact rounds to the nearest cent, it does not truncate", () => {
    expect(formatMoneyExact(34.784)).toBe("$34.78");
    expect(formatMoneyExact(34.786)).toBe("$34.79");
  });
  it("formatRoas rounds to the nearest hundredth, it does not truncate", () => {
    expect(formatRoas(9.864)).toBe("9.86x");
    expect(formatRoas(9.869)).toBe("9.87x");
  });
  it("a ROAS of exactly zero is a result, not n/a", () => {
    expect(formatRoas(0)).toBe("0.00x");
  });
});
