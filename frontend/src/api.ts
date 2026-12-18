import type { Outcome } from "./format";

/**
 * Wire types for the two API endpoints; they mirror the server responses. A `null` rate means n/a (no calls), and the page
 * shows it as "n/a", never as 0%.
 */
export interface Kpis {
  calls: number;
  bookedCount: number;
  answerRate: number | null;
  bookedRate: number | null;
  qualifiedOrBetterRate: number | null;
  bookedRevenue: number;
}

/** One marketing channel: its call total and a count for each of the six outcome states. */
export interface ChannelRow {
  channel: string;
  calls: number;
  outcomes: Record<Outcome, number>;
}

/** Response of `/api/dashboard`: figures for exactly one clock instant. */
export interface Dashboard {
  asOf: string;
  kpis: Kpis;
  channels: ChannelRow[];
}

/** The part of `/api/meta` the page uses: the clock bounds as ISO instants. */
export interface Meta {
  clock: { min: string; max: string; default: string };
}

/** Loads the clock bounds. Throws on a non-2xx response. */
export async function fetchMeta(signal: AbortSignal): Promise<Meta> {
  const res = await fetch("/api/meta", { signal });
  if (!res.ok) throw new Error(`Meta request failed (${res.status})`);
  return res.json();
}

/** Loads the dashboard at `asOf` (an ISO instant). The caller can cancel with `signal`. Throws on a non-2xx response. */
export async function fetchDashboard(asOf: string, signal: AbortSignal): Promise<Dashboard> {
  const res = await fetch(`/api/dashboard?asOf=${encodeURIComponent(asOf)}`, { signal });
  if (!res.ok) throw new Error(`Dashboard request failed (${res.status})`);
  return res.json();
}
