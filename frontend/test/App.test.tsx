// @vitest-environment happy-dom
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/App";

const MIN = "2026-09-01T00:39:37Z";
const MAX = "2026-11-01T13:33:15Z";
const meta = { clock: { min: MIN, max: MAX, default: MAX } };
const dash = (asOf: string) => ({
  asOf,
  kpis: { calls: 1, bookedCount: 0, answerRate: 1, bookedRate: 0, qualifiedOrBetterRate: 0, bookedRevenue: 0 },
  channels: [],
});

let failDashboard = false;
const asOfRequests: string[] = [];

beforeEach(() => {
  vi.useFakeTimers();
  failDashboard = false;
  asOfRequests.length = 0;
  vi.stubGlobal("fetch", async (url: string) => {
    if (url.startsWith("/api/meta")) return { ok: true, json: async () => meta };
    const asOf = decodeURIComponent(url.split("asOf=")[1]);
    asOfRequests.push(asOf);
    if (failDashboard) return { ok: false, status: 500, json: async () => ({}) };
    return { ok: true, json: async () => dash(asOf) };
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
