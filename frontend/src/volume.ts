/** Turns the server's volume buckets into chart rows. */

import type { Timeseries } from "./api";

/** One chart column. `label` is for people; `start` is the bucket's local wall-clock key. */
export interface ChartRow {
  start: string;
  label: string;
  calls: number;
  partial: boolean;
}

const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

/**
 * A readable label for a bucket key such as `2026-10-01T07:00:00` or `2026-08-31`. The key is already a local wall-clock
 * time, so it is read as text, never through a browser time zone, which would shift the date.
 */
export function bucketLabel(start: string, granularity: "hour" | "day"): string {
  const [date, time] = start.split("T");
  const [, month, day] = date.split("-").map(Number);
  const md = `${MONTHS[month - 1]} ${day}`;
  if (granularity === "day" || !time) return md;
  const hour = Number(time.slice(0, 2));
  return `${md}, ${hour % 12 === 0 ? 12 : hour % 12} ${hour < 12 ? "AM" : "PM"}`;
}

/** One row per bucket, zero buckets included, so the chart's total equals the filtered call count. */
export function toChartData(ts: Timeseries): ChartRow[] {
  const g = ts.granularity as "hour" | "day";
  return ts.buckets.map((b) => ({ start: b.start, label: bucketLabel(b.start, g), calls: b.calls, partial: b.partial }));
}
