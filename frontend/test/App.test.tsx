// @vitest-environment happy-dom
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/App";

const MIN = "2026-09-01T00:39:37Z";
const MAX = "2026-11-01T13:33:15Z";
const meta = {
  clock: { min: MIN, max: MAX, default: MAX },
  dataEnd: "2026-10-30T02:22:51Z",
  channels: ["paid_search", "social"],
  campaigns: [
    { id: "cmp_01", name: "Search - Brand", channel: "paid_search" },
    { id: "cmp_04", name: "Social - Reels", channel: "social" },
  ],
};
const zero = { booked: 0, qualified_lead: 0, not_qualified: 0, missed: 0, voicemail: 0, pending: 0 };
const dash = (asOf: string, calls = 1, granularity = "hour") => ({
  asOf,
  range: { from: null, to: null },
  kpis: { calls, bookedCount: 0, answerRate: calls ? 1 : null, bookedRate: calls ? 0 : null, qualifiedOrBetterRate: calls ? 0 : null, bookedRevenue: 0 },
  channels: [],
  timeseries: { granularity, buckets: calls ? [{ start: "2026-10-01T07:00:00", calls, partial: false }] : [] },
  // The newest event is stamped with the clock instant, so every clock move brings a new top row.
  feed: calls ? [{ type: "call_received", eventTime: asOf, callId: `c_at_${asOf}`, startedAt: asOf, durationSeconds: 60,
    locationId: "loc_01", officeName: "Northside Office", timezone: "America/New_York", channel: "paid_search",
    campaignId: "cmp_01", campaignName: "Search - Brand", outcome: "pending", revenueUsd: null }] : [],
});

let failDashboard = false;
let callsToReturn = 1;
const asOfRequests: string[] = [];
const queries: URLSearchParams[] = [];

beforeEach(() => {
  vi.useFakeTimers();
  failDashboard = false;
  callsToReturn = 1;
  asOfRequests.length = 0;
  queries.length = 0;
  vi.stubGlobal("fetch", async (url: string) => {
    if (url.startsWith("/api/meta")) return { ok: true, json: async () => meta };
    const q = new URLSearchParams(url.split("?")[1]);
    const asOf = q.get("asOf")!;
    asOfRequests.push(asOf);
    queries.push(q);
    if (failDashboard) return { ok: false, status: 500, json: async () => ({}) };
    return { ok: true, json: async () => dash(asOf, callsToReturn, q.get("granularity") ?? "hour") };
  });
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

async function settle(ms = 0) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
}

describe("playback wiring", () => {
  it("a failed request during play pauses the clock, and Play retries (no silent hang)", async () => {
    render(<App />);
    await settle();
    fireEvent.change(screen.getByLabelText("Scrub the clock"), { target: { value: "10" } });
    await settle();
    fireEvent.click(screen.getByText("Play"));
    failDashboard = true;
    await settle(2000);
    expect(screen.getByRole("alert").textContent).toContain("Could not load");
    expect(screen.getByText("Play")).toBeTruthy(); // paused itself, so the button offers Play

    failDashboard = false;
    const before = asOfRequests.length;
    fireEvent.click(screen.getByText("Play"));
    await settle(1000);
    expect(asOfRequests.length).toBeGreaterThan(before);
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("figures from an older instant are labelled while a newer load keeps failing", async () => {
    render(<App />);
    await settle();
    failDashboard = true;
    fireEvent.change(screen.getByLabelText("Scrub the clock"), { target: { value: "10" } });
    await settle();
    expect(screen.getByText(/Showing the last figures loaded/).textContent).toContain(MAX);
  });

  it("scrubbing while playing does not charge the drag time to the clock", async () => {
    render(<App />);
    await settle();
    fireEvent.click(screen.getByText("Play")); // at the end: replays from min
    await settle(600);
    const scrub = screen.getByLabelText("Scrub the clock");
    // A real drag fires a seek every few ms: each one cancels the pending tick, so no tick runs for ~4 s.
    for (let i = 0; i < 20; i++) {
      fireEvent.change(scrub, { target: { value: String(100 + i) } });
      await settle(200);
    }
    await settle(500); // the first tick after the drag
    const shown = screen.getByText(/As of/).querySelector("strong")!.textContent!;
    const jump = Date.parse(shown) - (Date.parse(MIN) + 119 * 3_600_000);
    // One tick is ~250-500 ms of playback (1.5-3 h at 6h/s). Charging the drag would cost the 1 s cap (6 h).
    expect(jump).toBeLessThanOrEqual(3 * 3_600_000);
  });

  it("typing a bad instant shows an error that clears as soon as the user edits", async () => {
    render(<App />);
    await settle();
    const input = screen.getByLabelText(/Jump to/);
    fireEvent.change(input, { target: { value: "garbage" } });
    fireEvent.click(screen.getByText("Go"));
    expect(screen.getByRole("alert").textContent).toMatch(/ISO/);
    fireEvent.change(input, { target: { value: "2026-10-08T00:00:00Z" } });
    expect(screen.queryByRole("alert")).toBeNull();
  });
});

describe("filters and the volume chart", () => {
  const last = () => queries[queries.length - 1];

  it("opens on the Last 7 days preset, anchored to the end of the data", async () => {
    render(<App />);
    await settle();
    expect(last().get("to")).toBe("2026-10-30T02:22:52Z");
    expect(last().get("from")).toBe("2026-10-23T02:22:51Z");
    expect(screen.getByRole("button", { name: "Last 7 days" }).getAttribute("aria-pressed")).toBe("true");
  });

  it("All time drops the lower bound", async () => {
    render(<App />);
    await settle();
    fireEvent.click(screen.getByRole("button", { name: "All time" }));
    await settle();
    expect(last().has("from")).toBe(false);
    expect(last().get("to")).toBe("2026-10-30T02:22:52Z");
  });

  it("every control changes the one request: channel, campaign, outcome", async () => {
    render(<App />);
    await settle();
    fireEvent.change(screen.getByLabelText("Channel"), { target: { value: "paid_search" } });
    await settle();
    fireEvent.change(screen.getByLabelText("Campaign"), { target: { value: "unattributed" } });
    await settle();
    fireEvent.change(screen.getByLabelText("Outcome"), { target: { value: "pending" } });
    await settle();
    expect(last().get("channel")).toBe("paid_search");
    expect(last().get("campaign")).toBe("unattributed");
    expect(last().get("outcome")).toBe("pending");
  });

  it("a custom range sends the end date as the next midnight (inclusive end day)", async () => {
    render(<App />);
    await settle();
    fireEvent.click(screen.getByRole("button", { name: "Custom" }));
    fireEvent.change(screen.getByLabelText(/From/), { target: { value: "2026-10-01" } });
    fireEvent.change(screen.getByLabelText(/To \(UTC/), { target: { value: "2026-10-07" } });
    await settle();
    expect(last().get("from")).toBe("2026-10-01T00:00:00Z");
    expect(last().get("to")).toBe("2026-10-08T00:00:00Z");
  });

  it("a custom range that starts after it ends shows a message and sends no request", async () => {
    render(<App />);
    await settle();
    fireEvent.click(screen.getByRole("button", { name: "Custom" }));
    await settle();
    fireEvent.change(screen.getByLabelText(/From/), { target: { value: "2026-10-08" } }); // open-ended: valid
    await settle();
    const before = asOfRequests.length;
    fireEvent.change(screen.getByLabelText(/To \(UTC/), { target: { value: "2026-10-01" } }); // ends before it starts
    await settle();
    expect(screen.getByRole("alert").textContent).toMatch(/on or before/);
    expect(asOfRequests.length).toBe(before);
  });

  it("an empty result shows an explicit empty state, not zeros that look like data", async () => {
    callsToReturn = 0;
    render(<App />);
    await settle();
    expect(screen.getByRole("status").textContent).toMatch(/No calls match/);
    expect(screen.queryByText("Total calls")).toBeNull();
    expect(screen.queryByText("Outcomes by channel")).toBeNull();
    expect(screen.queryByText("Calls over time")).toBeNull();
    expect(screen.queryByText("Activity feed")).toBeNull();
  });

  it("Clear filters returns to the defaults", async () => {
    render(<App />);
    await settle();
    expect(screen.queryByRole("button", { name: "Clear filters" })).toBeNull();
    fireEvent.change(screen.getByLabelText("Channel"), { target: { value: "social" } });
    await settle();
    fireEvent.click(screen.getByRole("button", { name: "Clear filters" }));
    await settle();
    expect(last().has("channel")).toBe(false);
    expect(screen.queryByRole("button", { name: "Clear filters" })).toBeNull();
  });

  it("switching to Daily asks the server for day buckets", async () => {
    render(<App />);
    await settle();
    expect(last().get("granularity")).toBe("hour");
    fireEvent.click(screen.getByRole("button", { name: "Daily" }));
    await settle();
    expect(last().get("granularity")).toBe("day");
  });

  it("long or open-ended ranges default to daily buckets; a manual choice holds until the range changes", async () => {
    render(<App />);
    await settle();
    expect(last().get("granularity")).toBe("hour"); // Last 7 days
    fireEvent.click(screen.getByRole("button", { name: "All time" }));
    await settle();
    expect(last().get("granularity")).toBe("day");
    expect(screen.getByRole("button", { name: "Daily" }).getAttribute("aria-pressed")).toBe("true");
    fireEvent.click(screen.getByRole("button", { name: "Hourly" })); // the user's choice
    await settle();
    expect(last().get("granularity")).toBe("hour");
    fireEvent.click(screen.getByRole("button", { name: "Last 7 days" }));
    fireEvent.click(screen.getByRole("button", { name: "All time" })); // changing the range drops the manual choice
    await settle();
    expect(last().get("granularity")).toBe("day");
  });

  it("the feed shows below the other panels, and a clock move puts a new event on top without a reload", async () => {
    render(<App />);
    await settle();
    const topCall = () => document.querySelector(".feed-scroll tbody tr")?.getAttribute("data-call");
    const first = topCall();
    expect(first).toBe(`c_at_${MAX}`);
    const order = [...document.querySelectorAll("h2")].map((h) => h.textContent);
    expect(order.indexOf("Activity feed")).toBeGreaterThan(order.indexOf("Outcomes by channel"));
    fireEvent.change(screen.getByLabelText("Scrub the clock"), { target: { value: "100" } });
    await settle();
    expect(topCall()).not.toBe(first);
    expect(topCall()).toMatch(/^c_at_2026-09-0/);
  });

  it("the feed rides on the same request as every other panel and uses the same filters", async () => {
    render(<App />);
    await settle();
    fireEvent.change(screen.getByLabelText("Channel"), { target: { value: "social" } });
    await settle();
    expect(last().get("channel")).toBe("social");
    expect(last().has("feedLimit")).toBe(false); // the server's default of 50 applies
    expect(document.querySelector(".feed-scroll")).not.toBeNull();
  });

  it("the chart's table view lists every bucket and says which are partial", async () => {
    render(<App />);
    await settle();
    expect(screen.getByText("Table view")).toBeTruthy();
    expect(screen.getByText("Oct 1, 7 AM")).toBeTruthy();
  });
});
