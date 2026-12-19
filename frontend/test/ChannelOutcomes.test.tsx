// @vitest-environment happy-dom
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import type { CampaignRow, ChannelRow } from "../src/api";
import { ChannelOutcomes } from "../src/ChannelOutcomes";

const zero = { booked: 0, qualified_lead: 0, not_qualified: 0, missed: 0, voicemail: 0, pending: 0 };
/** Spend, cost per booking (dollars) and ROAS for a row; the default is "no budget": zero spend and n/a. */
type Eff = { spend: number; costPerBooking: number | null; roas: number | null };
const noBudget: Eff = { spend: 0, costPerBooking: null, roas: null };
const campaign = (name: string, id: string | null, calls: number, o: Partial<typeof zero>, eff: Eff = noBudget): CampaignRow => ({
  campaignId: id, name, calls, outcomes: { ...zero, ...o },
  bookedRate: calls ? (o.booked ?? 0) / calls : null,
  qualifiedOrBetterRate: calls ? ((o.booked ?? 0) + (o.qualified_lead ?? 0)) / calls : null,
  bookedRevenue: (o.booked ?? 0) * 100, ...eff,
});
const channel = (name: string, campaigns: CampaignRow[], eff?: Eff): ChannelRow => {
  const calls = campaigns.reduce((n, c) => n + c.calls, 0);
  const booked = campaigns.reduce((n, c) => n + c.outcomes.booked, 0);
  const qualified = campaigns.reduce((n, c) => n + c.outcomes.qualified_lead, 0);
  const outcomes = { ...zero };
  for (const c of campaigns) for (const k of Object.keys(zero) as (keyof typeof zero)[]) outcomes[k] += c.outcomes[k];
  return { channel: name, calls, outcomes, bookedRate: calls ? booked / calls : null,
    qualifiedOrBetterRate: calls ? (booked + qualified) / calls : null, bookedRevenue: booked * 100, campaigns,
    ...(eff ?? { spend: campaigns.reduce((n, c) => n + c.spend, 0), costPerBooking: null, roas: null }) };
};

const data: ChannelRow[] = [
  channel("paid_search", [campaign("Brand", "cmp_1", 8, { booked: 2, qualified_lead: 2, not_qualified: 1, pending: 3 }),
    campaign("Unattributed", null, 2, { booked: 1, missed: 1 })]),
  channel("social", [campaign("Reels", "cmp_2", 5, { booked: 1, qualified_lead: 3 })]),
];

afterEach(cleanup);
const headerLabels = () => screen.getAllByRole("columnheader").map((h) => h.textContent!.replace(/[▲▼↕]/g, "").trim());
/** The text of one cell, found by its column header, so equal numbers in other columns cannot confuse a test. */
const cellText = (row: HTMLElement, header: string) => within(row).getAllByRole("cell")[headerLabels().indexOf(header) - 1].textContent;
const firstColumn = () => screen.getAllByRole("rowheader").map((e) => e.textContent!.replace(/[▸▾]\s*/, "").trim());

describe("ChannelOutcomes", () => {
  it("shows the booked rate next to the qualified-or-better rate for each channel", () => {
    render(<ChannelOutcomes channels={data} />);
    const row = screen.getByText("Paid search").closest("tr")!;
    expect(cellText(row, "Booked rate")).toBe("30.0%"); // booked 3 of 10
    expect(cellText(row, "Qualified-or-better rate")).toBe("50.0%"); // 5 of 10, pending stays in the denominator
    expect(screen.getByRole("button", { name: /Booked rate/ })).toBeTruthy();
    expect(screen.getByRole("button", { name: /Qualified-or-better rate/ })).toBeTruthy();
  });

  it("toggles outcome cells between counts and percent of the channel's calls", () => {
    render(<ChannelOutcomes channels={data} />);
    const row = () => screen.getByText("Paid search").closest("tr")!;
    expect(cellText(row(), "Pending")).toBe("3");
    fireEvent.click(screen.getByRole("button", { name: "% of calls" }));
    expect(cellText(row(), "Pending")).toBe("30.0%"); // pending is part of the denominator
    expect(cellText(row(), "Calls")).toBe("10"); // the total stays a count
    fireEvent.click(screen.getByRole("button", { name: "Counts" }));
    expect(cellText(row(), "Pending")).toBe("3");
  });

  it("sorts channels by qualified-or-better rate and by booked rate", () => {
    render(<ChannelOutcomes channels={data} />);
    expect(firstColumn()).toEqual(["Paid search", "Social"]); // default: most calls first
    fireEvent.click(screen.getByRole("button", { name: /Qualified-or-better rate/ }));
    expect(firstColumn()).toEqual(["Social", "Paid search"]); // 80% over 50%
    fireEvent.click(screen.getByRole("button", { name: /Qualified-or-better rate/ }));
    expect(firstColumn()).toEqual(["Paid search", "Social"]); // flipped
    fireEvent.click(screen.getByRole("button", { name: /Booked rate/ }));
    expect(firstColumn()).toEqual(["Paid search", "Social"]); // 30% over 20%
  });

  it("expands a channel to its campaigns, Unattributed included, and collapses again", () => {
    render(<ChannelOutcomes channels={data} />);
    expect(screen.queryByText("Brand")).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: /Paid search/ }));
    expect(screen.getByText("Brand")).toBeTruthy();
    expect(screen.getByText("Unattributed")).toBeTruthy();
    expect(screen.queryByText("Reels")).toBeNull(); // other channels stay collapsed
    fireEvent.click(screen.getByRole("button", { name: /Paid search/ }));
    expect(screen.queryByText("Brand")).toBeNull();
  });

  it("makes a campaign with no calls unmistakable: a 'No calls' label and a muted row", () => {
    const quiet = [channel("social", [campaign("Reels", "cmp_2", 5, { booked: 1 }), campaign("Idle", "cmp_9", 0, {})])];
    render(<ChannelOutcomes channels={quiet} />);
    fireEvent.click(screen.getByRole("button", { name: /Social/ }));
    const idle = screen.getByText("Idle").closest("tr")!;
    expect(within(idle).getByText("No calls")).toBeTruthy();
    expect(idle.className).toContain("empty");
    const busy = screen.getByText("Reels").closest("tr")!;
    expect(within(busy).queryByText("No calls")).toBeNull();
    expect(busy.className).not.toContain("empty");
  });

  it("keeps a channel with no calls in the table, muted and labelled, so spend with no calls is not hidden", () => {
    const rows = [
      channel("paid_search", [campaign("Brand", "cmp_1", 4, { booked: 1 })]),
      channel("display", [campaign("Retargeting", "cmp_7", 0, {})]),
    ];
    render(<ChannelOutcomes channels={rows} />);
    const display = screen.getByText("Display").closest("tr")!;
    expect(within(display).getByText("No calls")).toBeTruthy();
    expect(display.className).toContain("empty");
    expect(cellText(display, "Booked rate")).toBe("n/a");
    const busy = screen.getByText("Paid search").closest("tr")!;
    expect(within(busy).queryByText("No calls")).toBeNull();
    expect(busy.className).not.toContain("empty");
  });

  it("shows n/a for a campaign with no calls", () => {
    const quiet = [channel("social", [campaign("Reels", "cmp_2", 5, { booked: 1 }), campaign("Idle", "cmp_9", 0, {})])];
    render(<ChannelOutcomes channels={quiet} />);
    fireEvent.click(screen.getByRole("button", { name: /Social/ }));
    const idle = screen.getByText("Idle").closest("tr")!;
    expect(within(idle).getAllByText("n/a").length).toBeGreaterThanOrEqual(2);
  });

  it("efficiencyLabelsSayBudgetBasedEstimate: the headers say the figures assume the full budget, and the note says it is an estimate", () => {
    render(<ChannelOutcomes channels={data} />);
    expect(screen.getByText(/budget-based estimate/i)).toBeTruthy();
    const heads = headerLabels();
    const i = heads.indexOf("Booked revenue");
    expect(heads.slice(i + 1, i + 4)).toEqual(["Spend at full budget", "Cost per booking at full budget", "ROAS at full budget"]); // cost first, ROAS beside it
  });

  it("shows spend in whole dollars, cost per booking to the cent and ROAS as a multiple", () => {
    const rows = [channel("referral", [campaign("Review Sites", "cmp_11", 198, { booked: 69 }, { spend: 2400, costPerBooking: 34.78, roas: 9.86 })],
      { spend: 2400, costPerBooking: 34.78, roas: 9.86 })];
    render(<ChannelOutcomes channels={rows} />);
    const tr = screen.getByText("Referral").closest("tr")!;
    expect(cellText(tr, "Spend at full budget")).toBe("$2,400");
    expect(cellText(tr, "Cost per booking at full budget")).toBe("$34.78");
    expect(cellText(tr, "ROAS at full budget")).toBe("9.86x");
  });

  it("shows n/a, never $0 or infinity, when there is no budget; and with spend but no bookings, cost per booking is n/a and ROAS is 0.00x", () => {
    const rows = [channel("organic", [campaign("Website - Organic", "cmp_8", 5, { booked: 2 })], { spend: 0, costPerBooking: null, roas: null }),
      channel("social", [campaign("Reels", "cmp_4", 5, { missed: 5 }, { spend: 700, costPerBooking: null, roas: 0 })], { spend: 700, costPerBooking: null, roas: 0 })];
    render(<ChannelOutcomes channels={rows} />);
    const organic = screen.getByText("Organic").closest("tr")!;
    for (const h of ["Spend at full budget", "Cost per booking at full budget", "ROAS at full budget"]) expect(cellText(organic, h)).toBe("n/a");
    const social = screen.getByText("Social").closest("tr")!;
    expect(cellText(social, "Spend at full budget")).toBe("$700"); // spent, but nothing booked
    expect(cellText(social, "Cost per booking at full budget")).toBe("n/a");
    expect(cellText(social, "ROAS at full budget")).toBe("0.00x");
  });

  it("campaign rows carry their own efficiency, and Unattributed has none", () => {
    const rows = [channel("paid_search", [
      campaign("Brand", "cmp_1", 8, { booked: 4 }, { spend: 600, costPerBooking: 150, roas: 0.67 }),
      campaign("Unattributed", null, 2, { booked: 1 })], { spend: 600, costPerBooking: 150, roas: 0.67 })];
    render(<ChannelOutcomes channels={rows} />);
    fireEvent.click(screen.getByRole("button", { name: /Paid search/ }));
    const brand = screen.getByText("Brand").closest("tr")!;
    expect(cellText(brand, "Cost per booking at full budget")).toBe("$150.00");
    const un = screen.getByText("Unattributed").closest("tr")!;
    expect(cellText(un, "Spend at full budget")).toBe("n/a");
    expect(cellText(un, "Cost per booking at full budget")).toBe("n/a");
  });

  it("a campaign that spends but gets no calls shows its spend next to the No calls label", () => {
    const rows = [channel("display", [campaign("Retargeting", "cmp_7", 0, {}, { spend: 420, costPerBooking: null, roas: 0 })],
      { spend: 420, costPerBooking: null, roas: 0 })];
    render(<ChannelOutcomes channels={rows} />);
    fireEvent.click(screen.getByRole("button", { name: /Display/ }));
    const idle = screen.getByText("Retargeting").closest("tr")!;
    expect(within(idle).getByText("No calls")).toBeTruthy();
    expect(cellText(idle, "Spend at full budget")).toBe("$420");
    expect(cellText(idle, "Cost per booking at full budget")).toBe("n/a");
    expect(cellText(idle, "ROAS at full budget")).toBe("0.00x");
  });

  it("a small real spend shows its cents instead of $0", () => {
    const rows = [channel("social", [campaign("Reels", "cmp_4", 3, { booked: 1 }, { spend: 0.28, costPerBooking: 0.28, roas: 357.14 })],
      { spend: 0.28, costPerBooking: 0.28, roas: 357.14 })];
    render(<ChannelOutcomes channels={rows} />);
    expect(cellText(screen.getByText("Social").closest("tr")!, "Spend at full budget")).toBe("$0.28");
  });

  it("ROAS is styled as the secondary figure on channel rows and on campaign rows", () => {
    render(<ChannelOutcomes channels={[channel("referral", [campaign("Review Sites", "cmp_11", 10, { booked: 4 }, { spend: 100, costPerBooking: 25, roas: 4 })],
      { spend: 100, costPerBooking: 25, roas: 4 })]} />);
    fireEvent.click(screen.getByRole("button", { name: /Referral/ }));
    expect(screen.getByRole("columnheader", { name: "ROAS at full budget" }).className).toContain("secondary");
    for (const tr of [screen.getByText("Referral").closest("tr")!, screen.getByText("Review Sites").closest("tr")!]) {
      const cells = within(tr).getAllByRole("cell");
      expect(cells[headerLabels().indexOf("ROAS at full budget") - 1].className).toContain("secondary");
      expect(cells[headerLabels().indexOf("Cost per booking at full budget") - 1].className).not.toContain("secondary");
    }
  });

  it("each efficiency header explains itself on hover: a budget-based estimate that assumes the full daily budget is spent", () => {
    render(<ChannelOutcomes channels={data} />);
    for (const h of ["Spend at full budget", "Cost per booking at full budget", "ROAS at full budget"]) {
      const title = screen.getByRole("columnheader", { name: h }).getAttribute("title")!;
      expect(title).toMatch(/Budget-based estimate/);
      expect(title).toMatch(/full daily budget every day/);
      expect(title).toMatch(/bookings and revenue are real/i);
    }
  });

  it("the table scrolls in its own keyboard-focusable, named region, and the note is tied to the table", () => {
    render(<ChannelOutcomes channels={data} />);
    const region = screen.getByRole("region", { name: "Outcomes by channel table" });
    expect(region.getAttribute("tabindex")).toBe("0");
    expect(region.className).toContain("table-scroll");
    const table = within(region).getByRole("table");
    const describedBy = table.getAttribute("aria-describedby")!;
    const note = document.getElementById(describedBy)!.textContent!;
    expect(note).toMatch(/budget-based estimate/i);
    expect(note).toMatch(/full daily budget every day/);
    expect(note).toMatch(/bookings and revenue are real/i);
    expect(note).toMatch(/same share of their budget/);
  });
});
