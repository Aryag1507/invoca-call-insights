/**
 * Pure as-of clock logic. Every number on the page belongs to one clock instant, `asOf`; moving the clock
 * forward makes new calls and late outcomes appear. This module has no React and no timers: it is a reducer plus small
 * parsing and mapping helpers, so all of it is unit-tested without a browser. `Dashboard` in App.tsx owns the timer and
 * dispatches `advance` after each response arrives.
 */

/** Playback speeds: hours of data that pass per real second. The key is what the speed selector shows. */
export const SPEEDS = { "1h": 1, "6h": 6, "24h": 24 } as const; // hours of data per real second
/** One of the keys of {@link SPEEDS}. */
export type SpeedKey = keyof typeof SPEEDS;

/** The scrubber moves in one-hour steps. */
export const SCRUB_STEP_MS = 3_600_000;

/** One tick never advances by more than this much real time, so a stalled tab or a slow response cannot skip data. */
export const MAX_TICK_ELAPSED_MS = 1000;

/**
 * Everything about the clock. All instants are epoch milliseconds.
 *
 * - `minMs`, `maxMs`: the data bounds, from `/api/meta` (earliest and latest `updated_at`).
 * - `asOfMs`: the current instant, always within the bounds.
 * - `playing`, `speed`: playback state.
 */
export interface ClockState {
  minMs: number;
  maxMs: number;
  asOfMs: number;
  playing: boolean;
  speed: SpeedKey;
}

/**
 * What can happen to the clock: the user presses play or pause, picks a speed, or seeks (scrub or the date and time picker), and the
 * playback loop reports `elapsedMs` of real time since the last tick via `advance`.
 */
export type ClockAction =
  | { type: "play" }
  | { type: "pause" }
  | { type: "setSpeed"; speed: SpeedKey }
  | { type: "seek"; ms: number }
  | { type: "advance"; elapsedMs: number };

/** A paused clock at the latest instant, the "final" state, with the default speed of 6 hours per second. */
export function initClock(minMs: number, maxMs: number): ClockState {
  return { minMs, maxMs, asOfMs: maxMs, playing: false, speed: "6h" };
}

/** Keeps an instant inside the data bounds. */
const clamp = (ms: number, s: ClockState) => Math.min(s.maxMs, Math.max(s.minMs, ms));

/**
 * The clock's state transitions.
 *
 * - `play` at the very end restarts from the beginning (a replay); otherwise it resumes from the current instant.
 * - `advance` moves the instant by `elapsedMs x speed`, but only while playing (a late tick after pause changes
 *   nothing). Elapsed time is capped at {@link MAX_TICK_ELAPSED_MS} and ignored if negative or not finite.
 *   The result is floored to whole seconds so the instant sent to the server is exactly the instant it echoes back.
 *   Reaching the end stops playback.
 * - `seek` clamps into the data bounds.
 */
export function clockReducer(s: ClockState, a: ClockAction): ClockState {
  switch (a.type) {
    case "play":
      // At the end of the data, play replays from the start.
      return { ...s, playing: true, asOfMs: s.asOfMs >= s.maxMs ? s.minMs : s.asOfMs };
    case "pause":
      return { ...s, playing: false };
    case "setSpeed":
      return { ...s, speed: a.speed };
    case "seek":
      return { ...s, asOfMs: clamp(a.ms, s) };
    case "advance": {
      if (!s.playing) return s; // a late tick after pause must not move the clock
      // Whole seconds only, so the instant we send is exactly the instant the server echoes.
      const elapsed = Number.isFinite(a.elapsedMs) ? Math.min(Math.max(a.elapsedMs, 0), MAX_TICK_ELAPSED_MS) : 0;
      const next = Math.floor((s.asOfMs + elapsed * SPEEDS[s.speed] * 3600) / 1000) * 1000;
      return next >= s.maxMs ? { ...s, asOfMs: s.maxMs, playing: false } : { ...s, asOfMs: next };
    }
  }
}

const clockLabelFormat = new Intl.DateTimeFormat("en-US", {
  timeZone: "UTC", weekday: "short", day: "numeric", month: "short", year: "numeric",
  hour: "2-digit", minute: "2-digit", second: "2-digit", hourCycle: "h23",
});

/**
 * The clock as a readable UTC time with the weekday, such as `Sat 10 Oct 2026, 18:55 UTC`. Seconds are left out unless
 * asked for, because the picker works to the minute; they are shown when exact bounds matter. The text is assembled from
 * parts, so it does not depend on the browser's locale punctuation, and it always reads the UTC date.
 */
export function formatClockLabel(ms: number, withSeconds = false): string {
  const parts = clockLabelFormat.formatToParts(new Date(ms));
  const get = (type: string) => parts.find((p) => p.type === type)?.value ?? "";
  const time = `${get("hour")}:${get("minute")}${withSeconds ? `:${get("second")}` : ""}`;
  return `${get("weekday")} ${get("day")} ${get("month")} ${get("year")}, ${time} UTC`;
}

/** The clock in the form a date and time input expects: UTC, to the minute, such as `2026-10-10T18:55`. */
export function toPickerValue(ms: number): string {
  return new Date(ms).toISOString().slice(0, 16);
}

/** Result of reading the picker: the instant, or a message the UI shows to the user. */
export type PickerResult = { ok: true; ms: number } | { ok: false; message: string };

/**
 * Reads a date and time picker value as UTC and checks it against the data bounds. A value outside the earliest and
 * latest update (to the second) is rejected with a message naming both; so is an empty or unreadable value, and a date
 * that does not exist (the picker should never produce one, but nothing is silently rolled over to the next month).
 */
export function parsePickerValue(value: string, minMs: number, maxMs: number): PickerResult {
  const ms = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(value) ? Date.parse(`${value}:00Z`) : NaN;
  if (Number.isNaN(ms) || toPickerValue(ms) !== value) {
    return { ok: false, message: "Pick a valid date and time." };
  }
  if (ms < minMs || ms > maxMs) {
    return { ok: false, message: `Outside the data range: ${formatClockLabel(minMs, true)} to ${formatClockLabel(maxMs, true)}.` };
  }
  return { ok: true, ms };
}

/** The scrubber is an integer index in hour steps; its last index is exactly `maxMs`. */
export const scrubMax = (minMs: number, maxMs: number) => Math.ceil((maxMs - minMs) / SCRUB_STEP_MS);

/** Scrubber position to instant. The last position is exactly `maxMs`, so the slider can reach the end. */
export const indexToMs = (i: number, minMs: number, maxMs: number) => Math.min(maxMs, minMs + i * SCRUB_STEP_MS);

/** Instant to the nearest scrubber position; `maxMs` maps to the last position. */
export const msToIndex = (ms: number, minMs: number, maxMs: number) =>
  ms >= maxMs ? scrubMax(minMs, maxMs) : Math.round((ms - minMs) / SCRUB_STEP_MS);
