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
 * What can happen to the clock: the user presses play or pause, picks a speed, or seeks (scrub or typed jump), and the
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

/** Formats epoch milliseconds as an ISO-8601 UTC instant without milliseconds, e.g. `2026-11-01T13:33:15Z`. */
export function formatInstant(ms: number): string {
  return new Date(ms).toISOString().replace(".000Z", "Z");
}

/** Result of parsing the typed "jump to" instant: the instant, or a message the UI shows to the user. */
export type TypedAsOf = { ok: true; ms: number } | { ok: false; message: string };

/** ISO-8601 date-time that must carry a zone (`Z` or an offset); a bare local time is ambiguous, so it is rejected. */
const ISO_WITH_ZONE = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2})(?:\.\d+)?)?(?:Z|[+-]\d{2}:\d{2})$/;

/** True when the typed calendar fields exist (no 2026-09-31, no hour 24), so nothing is silently rolled over. */
function fieldsExist(m: RegExpExecArray): boolean {
  const [y, mo, d, h, mi, sec] = [m[1], m[2], m[3], m[4], m[5], m[6] ?? "0"].map(Number);
  const probe = new Date(Date.UTC(y, mo - 1, d));
  return probe.getUTCMonth() === mo - 1 && probe.getUTCDate() === d && h < 24 && mi < 60 && sec < 60;
}

/**
 * Validates an instant typed by the user. Accepts ISO-8601 with a zone, case-insensitively. Rejects text that
 * is not an instant, dates that do not exist (2026-09-31 would silently become October 1), and instants outside the
 * data bounds, naming the valid range in the message.
 */
export function parseTypedAsOf(text: string, minMs: number, maxMs: number): TypedAsOf {
  const t = text.trim().toUpperCase();
  const m = ISO_WITH_ZONE.exec(t);
  const ms = m && fieldsExist(m) ? Date.parse(t) : NaN;
  if (Number.isNaN(ms)) {
    return { ok: false, message: "Enter an ISO instant with a zone (Z or +hh:mm), e.g. 2026-10-08T00:00:00Z." };
  }
  if (ms < minMs || ms > maxMs) {
    return { ok: false, message: `Outside the data range: ${formatInstant(minMs)} to ${formatInstant(maxMs)}.` };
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
