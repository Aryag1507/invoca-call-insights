/** Labels for the KPI strip. Revenue is "Booked revenue" because only booked calls carry it. */
export const KPI_LABELS = {
  calls: "Total calls",
  answerRate: "Answer rate",
  bookedRate: "Booked rate",
  qualifiedOrBetterRate: "Qualified-or-better rate",
  bookedRevenue: "Booked revenue",
} as const;

/** The six outcome states in display order, with their labels. "pending" is an outcome that has not arrived yet. */
export const OUTCOME_LABELS = {
  booked: "Booked",
  qualified_lead: "Qualified lead",
  not_qualified: "Not qualified",
  missed: "Missed",
  voicemail: "Voicemail",
  pending: "Pending",
} as const;

/** An outcome key as the API sends it. */
export type Outcome = keyof typeof OUTCOME_LABELS;

const NA = "n/a";

/** `5000` becomes `5,000`. */
export function formatCount(n: number): string {
  return n.toLocaleString("en-US");
}

/** A fraction as a one-decimal percentage, `0.789` becomes `78.9%`. `null` means n/a (no calls), never 0%. */
export function formatPercent(rate: number | null): string {
  return rate === null ? NA : `${(rate * 100).toFixed(1)}%`;
}

/** Whole dollars, `$432,894`; `null` is "n/a". */
export function formatMoney(usd: number | null): string {
  return usd === null ? NA : `$${Math.round(usd).toLocaleString("en-US")}`;
}

/** `paid_search` becomes `Paid search`. */
export function channelLabel(channel: string): string {
  return channel.replace(/_/g, " ").replace(/^\w/, (c) => c.toUpperCase());
}
