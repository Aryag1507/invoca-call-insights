/** Pure as-of clock logic (REQ-08). No React, no timers: the hook drives `advance` after each response. */

export const SPEEDS = { "1h": 1, "6h": 6, "24h": 24 } as const; // hours of data per real second
export type SpeedKey = keyof typeof SPEEDS;

export const SCRUB_STEP_MS = 3_600_000;

/** One tick never advances by more than this much real time, so a stalled tab or a slow response cannot skip data. */
export const MAX_TICK_ELAPSED_MS = 1000;

export interface ClockState {
  minMs: number;
  maxMs: number;
  asOfMs: number;
  playing: boolean;
  speed: SpeedKey;
}

export type ClockAction =
  | { type: "play" }
  | { type: "pause" }
  | { type: "setSpeed"; speed: SpeedKey }
  | { type: "seek"; ms: number }
  | { type: "advance"; elapsedMs: number };

export function initClock(minMs: number, maxMs: number): ClockState {
  return { minMs, maxMs, asOfMs: maxMs, playing: false, speed: "6h" };
}

const clamp = (ms: number, s: ClockState) => Math.min(s.maxMs, Math.max(s.minMs, ms));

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

export function formatInstant(ms: number): string {
  return new Date(ms).toISOString().replace(".000Z", "Z");
}

export type TypedAsOf = { ok: true; ms: number } | { ok: false; message: string };

const ISO_WITH_ZONE = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2})(?:\.\d+)?)?(?:Z|[+-]\d{2}:\d{2})$/;

/** True when the typed calendar fields exist (no 2026-09-31, no hour 24), so nothing is silently rolled over. */
function fieldsExist(m: RegExpExecArray): boolean {
  const [y, mo, d, h, mi, sec] = [m[1], m[2], m[3], m[4], m[5], m[6] ?? "0"].map(Number);
  const probe = new Date(Date.UTC(y, mo - 1, d));
  return probe.getUTCMonth() === mo - 1 && probe.getUTCDate() === d && h < 24 && mi < 60 && sec < 60;
}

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

export const indexToMs = (i: number, minMs: number, maxMs: number) => Math.min(maxMs, minMs + i * SCRUB_STEP_MS);

export const msToIndex = (ms: number, minMs: number, maxMs: number) =>
  ms >= maxMs ? scrubMax(minMs, maxMs) : Math.round((ms - minMs) / SCRUB_STEP_MS);
