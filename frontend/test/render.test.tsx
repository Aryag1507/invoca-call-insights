import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import type { ChannelRow, Kpis } from "../src/api";
import { ChannelOutcomes } from "../src/ChannelOutcomes";
import { KpiStrip } from "../src/KpiStrip";

const kpis: Kpis = { calls: 5000, bookedCount: 1204, answerRate: 0.789, bookedRate: 0.2408, qualifiedOrBetterRate: 0.4568, bookedRevenue: 432894 };
const channels: ChannelRow[] = [
  { channel: "paid_search", calls: 10,
    outcomes: { booked: 1, qualified_lead: 2, not_qualified: 3, missed: 2, voicemail: 1, pending: 1 },
    bookedRate: 0.1, qualifiedOrBetterRate: 0.3, bookedRevenue: 100, spend: 0, costPerBooking: null, roas: null, campaigns: [] },
];

describe("rendered output", () => {
  it("KPI strip shows the five figures with the booked revenue label (AC-04.1)", () => {
    const html = renderToStaticMarkup(<KpiStrip kpis={kpis} />);
    for (const text of ["5,000", "78.9%", "24.1%", "1,204", "45.7%", "$432,894", "Booked revenue"]) {
      expect(html).toContain(text);
    }
  });
  it("shows n/a, not 0%, for a missing rate", () => {
    const html = renderToStaticMarkup(<KpiStrip kpis={{ ...kpis, calls: 0, answerRate: null }} />);
    expect(html).toContain("n/a");
  });
  it("channel table has all six outcome columns, pending included (AC-02.1)", () => {
    const html = renderToStaticMarkup(<ChannelOutcomes channels={channels} />);
    for (const text of ["Booked", "Qualified lead", "Not qualified", "Missed", "Voicemail", "Pending", "Paid search"]) {
      expect(html).toContain(text);
    }
  });
});
