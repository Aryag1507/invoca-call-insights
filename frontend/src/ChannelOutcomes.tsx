import { useState } from "react";
import type { CampaignRow, ChannelRow, RowStats } from "./api";
import { OUTCOME_LABELS, channelLabel, formatMoney, formatPercent, type Outcome } from "./format";
import { cellValue, nextSort, sortRows, type SortKey, type SortState, type ViewMode } from "./outcomesTable";

const OUTCOMES = Object.keys(OUTCOME_LABELS) as Outcome[];

/** A column header that sorts the table when clicked. */
function SortHeader({ label, sortKey, sort, onSort }: {
  label: string; sortKey: SortKey; sort: SortState; onSort: (k: SortKey) => void;
}) {
  const active = sort.key === sortKey;
  return (
    <th scope="col" className="num" aria-sort={active ? (sort.dir === "asc" ? "ascending" : "descending") : "none"}>
      <button type="button" className="sort" onClick={() => onSort(sortKey)}>
        {label} <span aria-hidden="true">{active ? (sort.dir === "asc" ? "▲" : "▼") : "↕"}</span>
      </button>
    </th>
  );
}

/** The figure cells shared by channel and campaign rows. */
function StatCells({ row, mode }: { row: RowStats; mode: ViewMode }) {
  return (
    <>
      <td className="num">{row.calls.toLocaleString("en-US")}</td>
      {OUTCOMES.map((o) => (
        <td className="num" key={o}>{cellValue(row.outcomes[o], row.calls, mode)}</td>
      ))}
      <td className="num">{formatPercent(row.bookedRate)}</td>
      <td className="num">{formatPercent(row.qualifiedOrBetterRate)}</td>
      <td className="num">{formatMoney(row.bookedRevenue)}</td>
    </>
  );
}

/**
 * Outcomes by channel. Each row shows the call total, a count (or percent of the row's calls) for all six outcome
 * states, pending included, then the booked rate beside the qualified-or-better rate, the two measures of which sources
 * bring in good calls, and booked revenue. Clicking a channel expands its campaigns, with an "Unattributed" row for
 * calls that have no campaign. A channel or campaign with no calls stays listed, muted and labelled "No calls", so it
 * never looks like it is missing. The call total and the two rates can be sorted.
 */
export function ChannelOutcomes({ channels }: { channels: ChannelRow[] }) {
  const [mode, setMode] = useState<ViewMode>("counts");
  const [sort, setSort] = useState<SortState>({ key: "calls", dir: "desc" });
  const [open, setOpen] = useState<ReadonlySet<string>>(new Set());

  const toggle = (channel: string) =>
    setOpen((prev) => {
      const next = new Set(prev);
      if (!next.delete(channel)) next.add(channel);
      return next;
    });
  const unattributed = (c: CampaignRow) => c.campaignId === null;

  return (
    <section>
      <div className="table-head">
        <h2>Outcomes by channel</h2>
        <div role="group" aria-label="Show outcomes as" className="segmented">
          <button type="button" aria-pressed={mode === "counts"} onClick={() => setMode("counts")}>Counts</button>
          <button type="button" aria-pressed={mode === "percent"} onClick={() => setMode("percent")}>% of calls</button>
        </div>
      </div>
      <table>
        <thead>
          <tr>
            <th scope="col">Channel</th>
            <SortHeader label="Calls" sortKey="calls" sort={sort} onSort={(k) => setSort(nextSort(sort, k))} />
            {OUTCOMES.map((o) => (
              <th scope="col" className="num" key={o}>{OUTCOME_LABELS[o]}</th>
            ))}
            <SortHeader label="Booked rate" sortKey="bookedRate" sort={sort} onSort={(k) => setSort(nextSort(sort, k))} />
            <SortHeader label="Qualified-or-better rate" sortKey="qualifiedOrBetterRate" sort={sort}
              onSort={(k) => setSort(nextSort(sort, k))} />
            <th scope="col" className="num">Booked revenue</th>
          </tr>
        </thead>
        <tbody>
          {sortRows(channels, sort).map((ch) => {
            const expanded = open.has(ch.channel);
            return [
              <tr key={ch.channel} className={ch.calls === 0 ? "empty" : undefined}>
                <th scope="row">
                  <button type="button" className="expander" aria-expanded={expanded} onClick={() => toggle(ch.channel)}>
                    <span aria-hidden="true">{expanded ? "▾" : "▸"}</span> <span>{channelLabel(ch.channel)}</span>
                  </button>
                  {ch.calls === 0 && <span className="no-calls">No calls</span>}
                </th>
                <StatCells row={ch} mode={mode} />
              </tr>,
              ...(expanded ? sortRows(ch.campaigns, sort, unattributed) : []).map((c) => (
                <tr key={`${ch.channel}/${c.campaignId ?? "unattributed"}`} className={c.calls === 0 ? "campaign empty" : "campaign"}>
                  <th scope="row">
                    {c.name}
                    {c.calls === 0 && <span className="no-calls">No calls</span>}
                  </th>
                  <StatCells row={c} mode={mode} />
                </tr>
              )),
            ];
          })}
        </tbody>
      </table>
    </section>
  );
}
