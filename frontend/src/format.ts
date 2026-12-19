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

/**
 * Estimated spend: whole dollars from $1 up, cents below it, and "n/a" for none. Cents below a dollar keep a small real
 * spend from reading as "$0", which would look the same as having no budget.
 */
export function formatSpend(usd: number): string {
  if (usd <= 0) return NA;
  return usd < 1 ? formatMoneyExact(usd) : formatMoney(usd);
}

/** Dollars and cents, `$34.78`; `null` is "n/a". Used where the cents matter, such as cost per booking. */
export function formatMoneyExact(usd: number | null): string {
  return usd === null ? NA : `$${usd.toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
}

/** Return on ad spend as a multiple to two decimals, `9.86x`; `null` is "n/a". */
export function formatRoas(roas: number | null): string {
  return roas === null ? NA : `${roas.toFixed(2)}x`;
}

/** `paid_search` becomes `Paid search`. */
export function channelLabel(channel: string): string {
  return channel.replace(/_/g, " ").replace(/^\w/, (c) => c.toUpperCase());
}

const MONTHS_SHORT = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

const zoneFormatters = new Map<string, Intl.DateTimeFormat>();

/** One formatter per zone: building them is the slow part, and a feed formats about a hundred times per tick. */
function formatterFor(timeZone: string): Intl.DateTimeFormat {
  let f = zoneFormatters.get(timeZone);
  if (!f) {
    f = new Intl.DateTimeFormat("en-US", {
      timeZone, month: "numeric", day: "numeric", hour: "numeric", minute: "2-digit", second: "2-digit",
      hour12: true, timeZoneName: "short",
    });
    zoneFormatters.set(timeZone, f);
  }
  return f;
}

/**
 * An instant as wall-clock time in an IANA zone, such as `Oct 10, 11:55:34 AM PDT`. The zone abbreviation is included
 * because the page mixes offices in different zones. The text is assembled from parts so it never contains the narrow
 * no-break spaces some browsers put before AM/PM. An unknown zone or an unreadable instant shows the raw text rather than
 * throwing, so one bad value cannot blank the whole page.
 */
export function formatLocalTime(iso: string, timeZone: string): string {
  try {
    const parts = formatterFor(timeZone).formatToParts(new Date(iso));
    const get = (type: string) => parts.find((p) => p.type === type)?.value ?? "";
    return `${MONTHS_SHORT[Number(get("month")) - 1]} ${get("day")}, ${get("hour")}:${get("minute")}:${get("second")} ${get("dayPeriod")} ${get("timeZoneName")}`;
  } catch {
    return iso;
  }
}

/** Call length, `1m 37s`, `2m` or `5s`. */
export function formatDuration(seconds: number): string {
  const m = Math.floor(seconds / 60);
  const s = seconds % 60;
  if (m === 0) return `${s}s`;
  return s === 0 ? `${m}m` : `${m}m ${s}s`;
}
