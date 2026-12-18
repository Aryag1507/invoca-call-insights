import type { Outcome } from "./format";

export interface Kpis {
  calls: number;
  bookedCount: number;
  answerRate: number | null;
  bookedRate: number | null;
  qualifiedOrBetterRate: number | null;
  bookedRevenue: number;
}

export interface ChannelRow {
  channel: string;
  calls: number;
  outcomes: Record<Outcome, number>;
}

export interface Dashboard {
  asOf: string;
  kpis: Kpis;
  channels: ChannelRow[];
}

export interface Meta {
  clock: { min: string; max: string; default: string };
}

export async function fetchMeta(signal: AbortSignal): Promise<Meta> {
  const res = await fetch("/api/meta", { signal });
  if (!res.ok) throw new Error(`Meta request failed (${res.status})`);
  return res.json();
}

export async function fetchDashboard(asOf: string, signal: AbortSignal): Promise<Dashboard> {
  const res = await fetch(`/api/dashboard?asOf=${encodeURIComponent(asOf)}`, { signal });
  if (!res.ok) throw new Error(`Dashboard request failed (${res.status})`);
  return res.json();
}
