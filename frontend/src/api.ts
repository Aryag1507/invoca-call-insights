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

export async function fetchDashboard(signal: AbortSignal): Promise<Dashboard> {
  const res = await fetch("/api/dashboard", { signal });
  if (!res.ok) throw new Error(`Dashboard request failed (${res.status})`);
  return res.json();
}
