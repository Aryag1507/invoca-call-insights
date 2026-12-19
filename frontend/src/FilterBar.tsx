import type { Meta } from "./api";
import { OUTCOME_LABELS, channelLabel } from "./format";
import { DEFAULT_FILTERS, hasActiveFilters, type FilterState, type RangePreset } from "./query";

interface Props {
  meta: Meta;
  filters: FilterState;
  onChange: (next: FilterState) => void;
}

const PRESETS: { key: RangePreset; label: string }[] = [
  { key: "last7", label: "Last 7 days" },
  { key: "all", label: "All time" },
];

/**
 * The one set of filters that drives every panel: date range (Last 7 days or All time, by when calls started), channel, campaign
 * (including Unattributed) and outcome (including Pending). They combine with AND. The page's data is fetched again
 * whenever any of them changes, so no panel can show unfiltered numbers.
 */
export function FilterBar({ meta, filters, onChange }: Props) {
  const set = (patch: Partial<FilterState>) => onChange({ ...filters, ...patch });
  return (
    <section className="filters" aria-label="Filters">
      <div className="filter-row">
        <span id="range-label" className="field-label">Calls started:</span>
        <div role="group" aria-labelledby="range-label" className="segmented">
          {PRESETS.map((p) => (
            <button key={p.key} type="button" aria-pressed={filters.range === p.key} onClick={() => set({ range: p.key })}>
              {p.label}
            </button>
          ))}
        </div>
      </div>
      <p className="hint">Which calls to include, by when they began.</p>
      <div className="filter-row">
        <label>
          Channel{" "}
          <select value={filters.channel} onChange={(e) => set({ channel: e.target.value })}>
            <option value="">All channels</option>
            {meta.channels.map((c) => <option key={c} value={c}>{channelLabel(c)}</option>)}
          </select>
        </label>
        <label>
          Campaign{" "}
          <select value={filters.campaign} onChange={(e) => set({ campaign: e.target.value })}>
            <option value="">All campaigns</option>
            <option value="unattributed">Unattributed</option>
            {meta.channels.map((ch) => (
              <optgroup key={ch} label={channelLabel(ch)}>
                {meta.campaigns.filter((c) => c.channel === ch).map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
              </optgroup>
            ))}
          </select>
        </label>
        <label>
          Outcome{" "}
          <select value={filters.outcome} onChange={(e) => set({ outcome: e.target.value })}>
            <option value="">All outcomes</option>
            {Object.entries(OUTCOME_LABELS).map(([k, label]) => <option key={k} value={k}>{label}</option>)}
          </select>
        </label>
        {hasActiveFilters(filters) && (
          <button type="button" onClick={() => onChange(DEFAULT_FILTERS)}>Clear filters</button>
        )}
      </div>
    </section>
  );
}
