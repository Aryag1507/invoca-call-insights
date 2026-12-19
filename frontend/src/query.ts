/** Filter state, the date-range presets, and the request query string. All pure, so they are unit-tested. */

/** Which date range is selected. */
export type RangePreset = "last7" | "all" | "custom";

/** Everything the filter bar controls. Empty strings mean "no filter". */
export interface FilterState {
  range: RangePreset;
  /** Custom range start, a `YYYY-MM-DD` date read as a UTC day. */
  customFrom: string;
  /** Custom range end, a `YYYY-MM-DD` date read as a UTC day, inclusive. */
  customTo: string;
  channel: string;
  /** A campaign id, or `unattributed`. */
  campaign: string;
  /** An outcome, or `pending`. */
  outcome: string;
}

/** A call-start range in epoch milliseconds; a null end is unbounded. */
export interface Range {
  from: number | null;
  to: number | null;
}

/** The starting filters: the Last 7 days preset and nothing else. */
export const DEFAULT_FILTERS: FilterState = {
  range: "last7", customFrom: "", customTo: "", channel: "", campaign: "", outcome: "",
};

const DAY_MS = 86_400_000;
const SECOND_MS = 1000;

/** True when anything other than the default range is selected. */
export function hasActiveFilters(f: FilterState): boolean {
  return f.range !== DEFAULT_FILTERS.range || f.channel !== "" || f.campaign !== "" || f.outcome !== "";
}

/**
 * The range for a rolling preset. It is anchored at the earlier of the clock and the last call, so scrubbing the clock
 * moves the window, and a finished dataset is not measured against a clock far past its end. The end is one second past
 * the anchor, because the request's end is exclusive and a call may start exactly at the anchor. "Last 7 days" never
 * starts before the first call: no calls exist earlier, and the spend estimate would otherwise charge budget for days the
 * data does not cover.
 */
export function presetRange(preset: "last7" | "all", asOfMs: number, dataStartMs: number, dataEndMs: number): Range {
  const anchor = Math.min(asOfMs, dataEndMs);
  return { from: preset === "last7" ? Math.max(anchor - 7 * DAY_MS, dataStartMs) : null, to: anchor + SECOND_MS };
}

/**
 * A custom range from two dates. Both are UTC days and the end day is included, so the request's end is the next
 * midnight. An empty field leaves that side unbounded. A start after the end is rejected with a message. Like "Last 7
 * days", it never starts before the first call, so the spend estimate is not charged for days the data does not cover;
 * a range that ends before the first call is kept as an empty range (start equal to end) and simply has no calls.
 */
export function customRange(from: string, to: string, dataStartMs: number):
  { ok: true; range: Range } | { ok: false; message: string } {
  const start = from ? Date.parse(`${from}T00:00:00Z`) : null;
  const end = to ? Date.parse(`${to}T00:00:00Z`) + DAY_MS : null;
  if (start !== null && end !== null && start >= end) {
    return { ok: false, message: "The start date must be on or before the end date." };
  }
  const clamped = start === null ? null : Math.max(start, dataStartMs);
  return { ok: true, range: { from: clamped !== null && end !== null ? Math.min(clamped, end) : clamped, to: end } };
}

/**
 * The bucket size to start with: hourly for ranges up to 14 days, daily for longer or open-ended ones, where hourly
 * would be a thousand hairline bars.
 */
export function defaultGranularity(range: Range): "hour" | "day" {
  return range.from !== null && range.to !== null && range.to - range.from <= 14 * DAY_MS ? "hour" : "day";
}

function iso(ms: number): string {
  return new Date(ms).toISOString().replace(".000Z", "Z");
}

/**
 * The query string for `/api/dashboard`: the clock instant, the range, each active filter and the volume bucket size.
 * Empty filters are left out.
 */
export function buildQuery(asOfMs: number, range: Range, filters: FilterState, granularity: "hour" | "day"): string {
  const q = new URLSearchParams();
  q.set("asOf", iso(asOfMs));
  if (range.from !== null) q.set("from", iso(range.from));
  if (range.to !== null) q.set("to", iso(range.to));
  if (filters.channel) q.set("channel", filters.channel);
  if (filters.campaign) q.set("campaign", filters.campaign);
  if (filters.outcome) q.set("outcome", filters.outcome);
  q.set("granularity", granularity);
  return q.toString();
}
