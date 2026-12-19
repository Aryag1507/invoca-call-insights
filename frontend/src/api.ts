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

/** The figures every table row carries, whether it is a channel or a campaign. */
export interface RowStats {
  calls: number;
  outcomes: Record<Outcome, number>;
  bookedRate: number | null;
  qualifiedOrBetterRate: number | null;
  bookedRevenue: number;
}

/** One campaign inside a channel. `campaignId` is null for the "Unattributed" row (calls with no campaign). */
export interface CampaignRow extends RowStats {
  campaignId: string | null;
  name: string;
}

/** One marketing channel with its campaigns; the campaign rows add up to the channel. */
export interface ChannelRow extends RowStats {
  channel: string;
  campaigns: CampaignRow[];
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
