// @vitest-environment happy-dom
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import type { CampaignRow, ChannelRow } from "../src/api";
import { ChannelOutcomes } from "../src/ChannelOutcomes";

const zero = { booked: 0, qualified_lead: 0, not_qualified: 0, missed: 0, voicemail: 0, pending: 0 };
const campaign = (name: string, id: string | null, calls: number, o: Partial<typeof zero>): CampaignRow => ({
  campaignId: id, name, calls, outcomes: { ...zero, ...o },
  bookedRate: calls ? (o.booked ?? 0) / calls : null,
  qualifiedOrBetterRate: calls ? ((o.booked ?? 0) + (o.qualified_lead ?? 0)) / calls : null,
  bookedRevenue: (o.booked ?? 0) * 100,
});
const channel = (name: string, campaigns: CampaignRow[]): ChannelRow => {
  const calls = campaigns.reduce((n, c) => n + c.calls, 0);
  const booked = campaigns.reduce((n, c) => n + c.outcomes.booked, 0);
  const qualified = campaigns.reduce((n, c) => n + c.outcomes.qualified_lead, 0);
  const outcomes = { ...zero };
  for (const c of campaigns) for (const k of Object.keys(zero) as (keyof typeof zero)[]) outcomes[k] += c.outcomes[k];
  return { channel: name, calls, outcomes, bookedRate: calls ? booked / calls : null,
    qualifiedOrBetterRate: calls ? (booked + qualified) / calls : null, bookedRevenue: booked * 100, campaigns };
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
});
