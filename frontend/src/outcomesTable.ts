/** Pure helpers for the outcomes table: how a cell is shown, and how rows are sorted. */

import { formatCount } from "./format";

/** Outcome cells show either counts or the percentage of the row's calls. */
export type ViewMode = "counts" | "percent";

/** The columns the table can be sorted by. */
export type SortKey = "calls" | "bookedRate" | "qualifiedOrBetterRate";

export interface SortState {
  key: SortKey;
  dir: "asc" | "desc";
}

/**
 * One outcome cell. In percent mode the share is of ALL the row's calls, pending included, so the six outcome shares
 * add up to 100%. With no calls there is no share to show: "n/a", never 0%.
 */
export function cellValue(count: number, totalCalls: number, mode: ViewMode): string {
  if (mode === "counts") return formatCount(count);
  return totalCalls === 0 ? "n/a" : `${((count / totalCalls) * 100).toFixed(1)}%`;
}

/**
 * Returns a sorted copy. A missing rate (null, "n/a") always goes last, whichever direction is chosen. Rows matching
 * `pinLast` stay at the end (used to keep the "Unattributed" row at the bottom).
 */
export function sortRows<T extends { calls: number; bookedRate: number | null; qualifiedOrBetterRate: number | null }>(
  rows: T[],
  sort: SortState,
  pinLast: (row: T) => boolean = () => false,
): T[] {
  const sign = sort.dir === "asc" ? 1 : -1;
  return [...rows].sort((a, b) => {
    if (pinLast(a) !== pinLast(b)) return pinLast(a) ? 1 : -1;
    const x = a[sort.key];
    const y = b[sort.key];
    if (x === null && y === null) return 0;
    if (x === null) return 1;
    if (y === null) return -1;
    return sign * (x - y);
  });
}

/** Clicking a new column sorts it high to low; clicking the active column flips the direction. */
export function nextSort(current: SortState, key: SortKey): SortState {
  if (current.key === key) return { key, dir: current.dir === "desc" ? "asc" : "desc" };
  return { key, dir: "desc" };
}
