// @vitest-environment happy-dom
import { cleanup, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import type { FeedRow } from "../src/api";
import { ActivityFeed } from "../src/ActivityFeed";

const row = (over: Partial<FeedRow>): FeedRow => ({
  type: "call_received", eventTime: "2026-10-10T18:55:34Z", callId: "c_000001", startedAt: "2026-10-10T18:50:00Z",
  durationSeconds: 97, locationId: "loc_07", officeName: "Bayside Office", timezone: "America/Los_Angeles",
  channel: "paid_search", campaignId: "cmp_01", campaignName: "Search - Brand Terms", outcome: "missed", revenueUsd: null, ...over,
});

afterEach(cleanup);
const headers = () => screen.getAllByRole("columnheader").map((h) => h.textContent!.trim());
const cell = (tr: HTMLElement, header: string) => within(tr).getAllByRole("cell")[headers().indexOf(header) - 1].textContent;

describe("ActivityFeed", () => {
  it("shows one row per event with the columns the spec lists", () => {
    render(<ActivityFeed feed={[row({}), row({ callId: "c_000002", type: "outcome_resolved" })]} />);
    expect(headers()).toEqual(["Event", "Event time (local)", "Call started (local)", "Office", "Channel", "Campaign", "Outcome", "Revenue", "Duration", "Call ID"]);
    expect(screen.getAllByRole("row").length).toBe(3); // header plus two events
  });

  it("labels the two event types", () => {
    render(<ActivityFeed feed={[row({}), row({ callId: "c_000002", type: "outcome_resolved" })]} />);
    expect(screen.getByText("Call received")).toBeTruthy();
    expect(screen.getByText("Outcome resolved")).toBeTruthy();
  });

  it("shows both times in the office's own zone", () => {
    render(<ActivityFeed feed={[row({})]} />);
    const tr = screen.getByText("Call received").closest("tr")!;
    expect(cell(tr, "Event time (local)")).toBe("Oct 10, 11:55:34 AM PDT");
    expect(cell(tr, "Call started (local)")).toBe("Oct 10, 11:50:00 AM PDT");
    expect(cell(tr, "Office")).toBe("Bayside Office");
  });

  it("the same instant reads differently for an office in another zone", () => {
    render(<ActivityFeed feed={[row({ timezone: "America/New_York", officeName: "Northside Office" })]} />);
    expect(cell(screen.getByText("Call received").closest("tr")!, "Event time (local)")).toBe("Oct 10, 2:55:34 PM EDT");
  });

  it("shows the call id on every row, so a row can be looked up in the source system", () => {
    render(<ActivityFeed feed={[row({ callId: "c_000021", type: "outcome_resolved" }), row({ callId: "c_000021" })]} />);
    const rows = screen.getAllByRole("row").slice(1);
    expect(rows.map((r) => cell(r, "Call ID"))).toEqual(["c_000021", "c_000021"]);
  });

  it("shows duration on call-received rows only", () => {
    render(<ActivityFeed feed={[row({}), row({ callId: "c_000002", type: "outcome_resolved" })]} />);
    expect(cell(screen.getByText("Call received").closest("tr")!, "Duration")).toBe("1m 37s");
    expect(cell(screen.getByText("Outcome resolved").closest("tr")!, "Duration")).toBe("");
  });

  it("shows Unattributed when the call has no campaign, and the campaign name otherwise", () => {
    render(<ActivityFeed feed={[row({}), row({ callId: "c_000002", campaignId: null, campaignName: null })]} />);
    expect(screen.getByText("Unattributed")).toBeTruthy();
    expect(screen.getByText("Search - Brand Terms")).toBeTruthy();
  });

  it("shows the outcome (pending when unknown) and revenue when there is one", () => {
    render(<ActivityFeed feed={[row({ callId: "c_1", outcome: "pending" }), row({ callId: "c_2", outcome: "booked", revenueUsd: 179 })]} />);
    const rows = screen.getAllByText("Call received").map((e) => e.closest("tr")!);
    expect(cell(rows[0], "Outcome")).toBe("Pending");
    expect(cell(rows[0], "Revenue")).toBe("");
    expect(cell(rows[1], "Outcome")).toBe("Booked");
    expect(cell(rows[1], "Revenue")).toBe("$179");
  });

  it("keeps the rows in the order given, even when the server's order is not what a client sort would give", () => {
    // Newest first by time; the older event carries the LARGER call id, so a re-sort by time or by id would change it.
    render(<ActivityFeed feed={[
      row({ callId: "c_000001", eventTime: "2026-10-10T18:55:00Z" }),
      row({ callId: "c_000009", eventTime: "2026-10-10T18:50:00Z" }),
    ]} />);
    expect(screen.getAllByRole("row").slice(1).map((r) => r.getAttribute("data-call"))).toEqual(["c_000001", "c_000009"]);
  });

  it("shows every row it is given, not just the first few", () => {
    const many = Array.from({ length: 30 }, (_, i) => row({ callId: `c_${String(i).padStart(6, "0")}` }));
    render(<ActivityFeed feed={many} />);
    expect(screen.getAllByRole("row").length).toBe(31);
  });

  it("shows the outcome and revenue on an Outcome resolved row (the visible half of c_000021: booked, $179)", () => {
    render(<ActivityFeed feed={[row({ type: "outcome_resolved", callId: "c_000021", outcome: "booked", revenueUsd: 179 })]} />);
    const tr = screen.getByText("Outcome resolved").closest("tr")!;
    expect(cell(tr, "Outcome")).toBe("Booked");
    expect(cell(tr, "Revenue")).toBe("$179");
  });

  it("shows the channel by name, and a zero revenue as $0", () => {
    render(<ActivityFeed feed={[row({ outcome: "booked", revenueUsd: 0 })]} />);
    const tr = screen.getByText("Call received").closest("tr")!;
    expect(cell(tr, "Channel")).toBe("Paid search");
    expect(cell(tr, "Revenue")).toBe("$0");
  });

  it("a call with both an Outcome resolved and a Call received row shows two rows with stable identity across updates", () => {
    const both = [row({ type: "outcome_resolved", callId: "c_000021" }), row({ type: "call_received", callId: "c_000021" })];
    const errors: unknown[] = [];
    const original = console.error;
    console.error = (...a: unknown[]) => errors.push(a);
    try {
      const { rerender } = render(<ActivityFeed feed={both} />);
      const before = screen.getAllByRole("row").slice(1);
      expect(before.length).toBe(2);
      // A newer event arrives on top: the existing rows must be reused, not recreated.
      rerender(<ActivityFeed feed={[row({ callId: "c_000099" }), ...both]} />);
      const after = screen.getAllByRole("row").slice(1);
      expect(after.length).toBe(3);
      expect(after[1]).toBe(before[0]);
      expect(after[2]).toBe(before[1]);
    } finally {
      console.error = original;
    }
    expect(errors).toEqual([]); // no duplicate-key warning from React
  });

  it("does not blank the page when a row has a bad time zone or instant", () => {
    render(<ActivityFeed feed={[row({ timezone: "US/Nowhere", callId: "c_bad" }), row({ callId: "c_good" })]} />);
    expect(screen.getAllByRole("row").length).toBe(3);
  });

  it("shows an unknown type or outcome as the raw text, not blank", () => {
    render(<ActivityFeed feed={[row({ type: "mystery" as FeedRow["type"], outcome: "won" as FeedRow["outcome"] })]} />);
    expect(screen.getByText("mystery")).toBeTruthy();
    expect(screen.getByText("won")).toBeTruthy();
  });

  it("the scrolling box is keyboard-focusable and named, and says how many events it shows", () => {
    render(<ActivityFeed feed={[row({}), row({ callId: "c_2" })]} />);
    const box = screen.getByRole("region", { name: "Newest events" });
    expect(box.getAttribute("tabindex")).toBe("0");
    expect(screen.getByText(/Newest 2 events/)).toBeTruthy();
  });

  it("says so when there are no events", () => {
    render(<ActivityFeed feed={[]} />);
    expect(screen.getByText(/No events/)).toBeTruthy();
  });
});
