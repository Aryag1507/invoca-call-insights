// @vitest-environment happy-dom
import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/App";

const MIN = "2026-09-01T00:39:37Z";
const MAX = "2026-11-01T13:33:15Z";
const meta = {
  clock: { min: MIN, max: MAX, default: MAX },
  dataStart: "2026-09-01T00:39:12Z",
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
  channels: channelsToReturn,
  timeseries: { granularity, buckets: calls ? [{ start: "2026-10-01T07:00:00", calls, partial: false }] : [] },
  // The newest event is stamped with the clock instant, so every clock move brings a new top row.
  feed: calls ? [{ type: "call_received", eventTime: asOf, callId: `c_at_${asOf}`, startedAt: asOf, durationSeconds: 60,
    locationId: "loc_01", officeName: "Northside Office", timezone: "America/New_York", channel: "paid_search",
    campaignId: "cmp_01", campaignName: "Search - Brand", outcome: "pending", revenueUsd: null }] : [],
});

let failDashboard = false;
let channelsToReturn: unknown[] = [];
let callsToReturn = 1;
const asOfRequests: string[] = [];
const queries: URLSearchParams[] = [];
const last = () => queries[queries.length - 1];

beforeEach(() => {
  vi.useFakeTimers();
  failDashboard = false;
  channelsToReturn = [];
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
    const shown = (screen.getByLabelText(/Date and time/) as HTMLInputElement).value; // minute precision, UTC
    const jump = Date.parse(`${shown}:00Z`) - (Date.parse(MIN) + 119 * 3_600_000);
    // One tick is ~250-500 ms of playback (1.5-3 h at 6h/s). Charging the drag would cost the 1 s cap (6 h).
    expect(jump).toBeLessThanOrEqual(3 * 3_600_000);
  });

  it("the clock shows a readable UTC label and a hint, and no typed-instant box", async () => {
    render(<App />);
    await settle();
    expect(screen.getByText("Data as of:").parentElement!.textContent).toContain("Sun 1 Nov 2026, 13:33 UTC");
    expect(screen.getByText("Move this to replay the data as it arrived.")).toBeTruthy();
    expect(screen.queryByLabelText(/Jump to/)).toBeNull();
    expect(screen.queryByText("Go")).toBeNull();
    expect(document.querySelectorAll('input[type="text"]').length).toBe(0);
  });

  it("the picker is labelled UTC and starts at the clock to the minute", async () => {
    render(<App />);
    await settle();
    const picker = screen.getByLabelText("Date and time (UTC)") as HTMLInputElement;
    expect(picker.type).toBe("datetime-local");
    expect(picker.value).toBe("2026-11-01T13:33");
  });

  it("picking an in-range time moves the clock, and the next minute moves it again", async () => {
    render(<App />);
    await settle();
    const picker = screen.getByLabelText(/Date and time/) as HTMLInputElement;
    fireEvent.change(picker, { target: { value: "2026-10-10T18:55" } });
    await settle();
    expect(last().get("asOf")).toBe("2026-10-10T18:55:00Z");
    expect(screen.getByText("Data as of:").parentElement!.textContent).toContain("Sat 10 Oct 2026, 18:55 UTC");
    fireEvent.change(picker, { target: { value: "2026-10-10T18:56" } });
    await settle();
    expect(last().get("asOf")).toBe("2026-10-10T18:56:00Z");
    expect(screen.getByText("Data as of:").parentElement!.textContent).toContain("Sat 10 Oct 2026, 18:56 UTC");
  });

  it("an out-of-range pick shows a message and leaves the clock and the picker where they were", async () => {
    render(<App />);
    await settle();
    const picker = screen.getByLabelText(/Date and time/) as HTMLInputElement;
    // Start mid-data, so a wrongly accepted value could not be hidden by the clock already sitting at an end.
    fireEvent.change(picker, { target: { value: "2026-10-10T18:55" } });
    await settle();
    const requests = asOfRequests.length;
    for (const outside of ["2026-12-01T00:00", "2026-08-01T00:00"]) {
      fireEvent.change(picker, { target: { value: outside } });
      await settle();
      expect(screen.getByRole("alert").textContent).toMatch(/Outside the data range/);
      expect(screen.getByRole("alert").textContent).toContain("Tue 1 Sep 2026, 00:39:37 UTC");
      expect(picker.value).toBe("2026-10-10T18:55"); // unchanged
      expect(screen.getByText("Data as of:").parentElement!.textContent).toContain("Sat 10 Oct 2026, 18:55 UTC");
      expect(asOfRequests.length).toBe(requests); // nothing was fetched for the rejected value
    }
  });

  it("clearing the picker (a half-edited field) is ignored: no message and the clock does not move", async () => {
    render(<App />);
    await settle();
    const picker = screen.getByLabelText(/Date and time/) as HTMLInputElement;
    fireEvent.change(picker, { target: { value: "2026-10-10T18:55" } });
    await settle();
    const requests = asOfRequests.length;
    fireEvent.change(picker, { target: { value: "" } });
    await settle();
    expect(screen.queryByRole("alert")).toBeNull();
    expect(asOfRequests.length).toBe(requests);
    expect(screen.getByText("Data as of:").parentElement!.textContent).toContain("Sat 10 Oct 2026, 18:55 UTC");
  });

  it("the message goes away after the next valid pick or after the slider moves", async () => {
    render(<App />);
    await settle();
    const picker = screen.getByLabelText(/Date and time/) as HTMLInputElement;
    fireEvent.change(picker, { target: { value: "2026-12-01T00:00" } });
    expect(screen.getByRole("alert")).toBeTruthy();
    fireEvent.change(picker, { target: { value: "2026-10-10T18:55" } });
    expect(screen.queryByRole("alert")).toBeNull();
    fireEvent.change(picker, { target: { value: "2026-12-01T00:00" } });
    expect(screen.getByRole("alert")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Scrub the clock"), { target: { value: "10" } });
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("the message also goes away when playback moves the clock", async () => {
    render(<App />);
    await settle();
    fireEvent.change(screen.getByLabelText("Scrub the clock"), { target: { value: "10" } });
    await settle();
    fireEvent.change(screen.getByLabelText(/Date and time/), { target: { value: "2026-12-01T00:00" } });
    expect(screen.getByRole("alert")).toBeTruthy();
    fireEvent.click(screen.getByText("Play"));
    await settle(2500);
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("the picker follows the slider", async () => {
    render(<App />);
    await settle();
    fireEvent.change(screen.getByLabelText("Scrub the clock"), { target: { value: "100" } });
    await settle();
    const picker = screen.getByLabelText(/Date and time/) as HTMLInputElement;
    expect(picker.value).toBe(new Date(Date.parse(MIN) + 100 * 3_600_000).toISOString().slice(0, 16));
  });

  it("the picker follows playback", async () => {
    render(<App />);
    await settle();
    fireEvent.change(screen.getByLabelText("Scrub the clock"), { target: { value: "10" } });
    await settle();
    const picker = screen.getByLabelText(/Date and time/) as HTMLInputElement;
    const before = picker.value;
    fireEvent.click(screen.getByText("Play"));
    await settle(2500);
    expect(picker.value > before).toBe(true); // ISO-style text sorts in time order
  });

  it("the date range offers Last 7 days, All time and Custom, with a label and a hint", async () => {
    render(<App />);
    await settle();
    const group = screen.getByRole("group", { name: "Calls started:" });
    expect(within(group).getAllByRole("button").map((b) => b.textContent)).toEqual(["Last 7 days", "All time", "Custom"]);
    expect(document.querySelectorAll('input[type="date"]').length).toBe(0); // the pickers appear only for Custom
    expect(screen.getByText("Which calls to include, by when they began.")).toBeTruthy();
  });

  it("Custom shows two UTC date pickers limited to the days the data covers", async () => {
    render(<App />);
    await settle();
    fireEvent.click(screen.getByRole("button", { name: "Custom" }));
    const from = screen.getByLabelText(/From/) as HTMLInputElement;
    const to = screen.getByLabelText(/To \(UTC/) as HTMLInputElement;
    expect([from.type, to.type]).toEqual(["date", "date"]);
    for (const input of [from, to]) {
      expect(input.min).toBe("2026-09-01"); // the first call's UTC day
      expect(input.max).toBe("2026-10-30"); // the last call's UTC day
    }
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
    fireEvent.change(screen.getByLabelText(/From/), { target: { value: "2026-10-08" } }); // open-ended: valid
    await settle();
    const before = asOfRequests.length;
    fireEvent.change(screen.getByLabelText(/To \(UTC/), { target: { value: "2026-10-01" } }); // ends before it starts
    await settle();
    expect(screen.getByRole("alert").textContent).toMatch(/on or before/);
    expect(asOfRequests.length).toBe(before);
  });

  it("a custom start before the first call is sent as the first call, so no spend is charged for days with no data", async () => {
    render(<App />);
    await settle();
    fireEvent.click(screen.getByRole("button", { name: "Custom" }));
    fireEvent.change(screen.getByLabelText(/From/), { target: { value: "2026-08-01" } });
    fireEvent.change(screen.getByLabelText(/To \(UTC/), { target: { value: "2026-09-10" } });
    await settle();
    expect(last().get("from")).toBe("2026-09-01T00:39:12Z");
    expect(last().get("to")).toBe("2026-09-11T00:00:00Z");
  });

  it("picking dates changes which calls are included, never the clock", async () => {
    render(<App />);
    await settle();
    const label = () => screen.getByText("Data as of:").parentElement!.textContent;
    const before = label();
    fireEvent.click(screen.getByRole("button", { name: "Custom" }));
    fireEvent.change(screen.getByLabelText(/From/), { target: { value: "2026-10-01" } });
    fireEvent.change(screen.getByLabelText(/To \(UTC/), { target: { value: "2026-10-07" } });
    await settle();
    expect(label()).toBe(before);
    expect(last().get("asOf")).toBe("2026-11-01T13:33:15Z");
  });

  it("a long custom range starts daily, a short one hourly, and a manual choice resets when the dates change", async () => {
    render(<App />);
    await settle();
    fireEvent.click(screen.getByRole("button", { name: "Custom" }));
    fireEvent.change(screen.getByLabelText(/From/), { target: { value: "2026-10-01" } });
    fireEvent.change(screen.getByLabelText(/To \(UTC/), { target: { value: "2026-10-05" } });
    await settle();
    expect(last().get("granularity")).toBe("hour"); // 5 days
    fireEvent.click(screen.getByRole("button", { name: "Daily" })); // the user's choice
    await settle();
    expect(last().get("granularity")).toBe("day");
    fireEvent.change(screen.getByLabelText(/To \(UTC/), { target: { value: "2026-10-06" } }); // dates change: choice dropped
    await settle();
    expect(last().get("granularity")).toBe("hour");
    fireEvent.change(screen.getByLabelText(/To \(UTC/), { target: { value: "2026-10-28" } }); // 28 days
    await settle();
    expect(last().get("granularity")).toBe("day");
  });

  it("opens on the Last 7 days preset, anchored to the end of the data", async () => {
    render(<App />);
    await settle();
    expect(last().get("to")).toBe("2026-10-30T02:22:52Z");
    expect(last().get("from")).toBe("2026-10-23T02:22:51Z");
    expect(screen.getByRole("button", { name: "Last 7 days" }).getAttribute("aria-pressed")).toBe("true");
  });

  it("early in the replay, Last 7 days starts at the first call and not a week before the clock", async () => {
    render(<App />);
    await settle();
    fireEvent.change(screen.getByLabelText("Scrub the clock"), { target: { value: "10" } }); // 10 hours into the data
    await settle();
    expect(last().get("from")).toBe("2026-09-01T00:39:12Z");
    expect(last().get("asOf")).toBe("2026-09-01T10:39:37Z");
    fireEvent.change(screen.getByLabelText("Scrub the clock"), { target: { value: "400" } }); // well past the first week
    await settle();
    expect(new Date(last().get("from")!).getTime()).toBe(new Date(last().get("to")!).getTime() - 7 * 86_400_000 - 1000);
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

  it("the efficiency cells render from the API response: spend, cost per booking and ROAS", async () => {
    const zero = { booked: 0, qualified_lead: 0, not_qualified: 0, missed: 0, voicemail: 0, pending: 0 };
    channelsToReturn = [{ channel: "referral", calls: 454, outcomes: { ...zero, booked: 145 }, bookedRate: 0.319, qualifiedOrBetterRate: 0.526,
      bookedRevenue: 51039, spend: 5400, costPerBooking: 39.13, roas: 9.07, campaigns: [] }];
    render(<App />);
    await settle();
    const row = screen.getByText("Referral").closest("tr")!;
    expect(row.textContent).toContain("$5,400");
    expect(row.textContent).toContain("$39.13");
    expect(row.textContent).toContain("9.07x");
  });
});
