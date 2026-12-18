export const KPI_LABELS = {
  calls: "Total calls",
  answerRate: "Answer rate",
  bookedRate: "Booked rate",
  qualifiedOrBetterRate: "Qualified-or-better rate",
  bookedRevenue: "Booked revenue",
} as const;

export const OUTCOME_LABELS = {
  booked: "Booked",
  qualified_lead: "Qualified lead",
  not_qualified: "Not qualified",
  missed: "Missed",
  voicemail: "Voicemail",
  pending: "Pending",
} as const;

export type Outcome = keyof typeof OUTCOME_LABELS;

const NA = "n/a";

export function formatCount(n: number): string {
  return n.toLocaleString("en-US");
}

/** `null` means n/a (no calls), never 0%. */
export function formatPercent(rate: number | null): string {
  return rate === null ? NA : `${(rate * 100).toFixed(1)}%`;
}

export function formatMoney(usd: number | null): string {
  return usd === null ? NA : `$${Math.round(usd).toLocaleString("en-US")}`;
}

export function channelLabel(channel: string): string {
  return channel.replace(/_/g, " ").replace(/^\w/, (c) => c.toUpperCase());
}
