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
  /** Budget-based estimate: daily budget times the days in the window. Zero when there is no budget. */
  spend: number;
  /** Spend over attributed bookings; null (n/a) with no spend or no bookings. */
  costPerBooking: number | null;
  /** Attributed booked revenue over spend; null (n/a) only when there is no spend, 0 with spend but no revenue. */
  roas: number | null;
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

/** One volume bucket: calls in a local wall-clock hour or day. `partial` means the bucket is not fully inside the data. */
export interface Bucket {
  start: string;
  calls: number;
  partial: boolean;
}

/** Calls per local-time bucket. */
export interface Timeseries {
  granularity: string;
  buckets: Bucket[];
}

/**
 * One activity-feed event. Times are UTC instants, shown in the office's `timezone`. Outcome and revenue are the call's
 * current state, and `outcome` is `pending` when unknown.
 */
export interface FeedRow {
  type: "call_received" | "outcome_resolved";
  eventTime: string;
  callId: string;
  startedAt: string;
  durationSeconds: number;
  locationId: string;
  officeName: string;
  timezone: string;
  channel: string;
  campaignId: string | null;
  campaignName: string | null;
  outcome: Outcome;
  revenueUsd: number | null;
}

/** Response of `/api/dashboard`: figures for exactly one clock instant and one set of filters. */
export interface Dashboard {
  asOf: string;
  kpis: Kpis;
  channels: ChannelRow[];
  timeseries: Timeseries;
  feed: FeedRow[];
}

/** A catalog campaign, for the campaign filter. */
export interface CampaignInfo {
  id: string;
  name: string;
  channel: string;
}

/** The part of `/api/meta` the page uses: the clock bounds, the span of call starts, and the filter choices. */
export interface Meta {
  clock: { min: string; max: string; default: string };
  /** Earliest call start; "Last 7 days" never starts before it. */
  dataStart: string;
  /** Latest call start; the "Last 7 days" and "All time" presets anchor here once the clock is past it. */
  dataEnd: string;
  channels: string[];
  campaigns: CampaignInfo[];
}

/** Loads the clock bounds and filter choices. Throws on a non-2xx response. */
export async function fetchMeta(signal: AbortSignal): Promise<Meta> {
  const res = await fetch("/api/meta", { signal });
  if (!res.ok) throw new Error(`Meta request failed (${res.status})`);
  return res.json();
}

/** Loads the dashboard for a query string built by `buildQuery`. The caller can cancel with `signal`. Throws on a non-2xx response. */
export async function fetchDashboard(query: string, signal: AbortSignal): Promise<Dashboard> {
  const res = await fetch(`/api/dashboard?${query}`, { signal });
  if (!res.ok) throw new Error(`Dashboard request failed (${res.status})`);
  return res.json();
}
