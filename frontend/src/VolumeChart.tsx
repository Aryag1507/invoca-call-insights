import { Bar, BarChart, CartesianGrid, Cell, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import type { Timeseries } from "./api";
import { formatCount } from "./format";
import { toChartData, type ChartRow } from "./volume";

interface Props {
  timeseries: Timeseries;
  onGranularity: (g: "hour" | "day") => void;
}

/** Hover card for one bucket: its label, the call count, and a note when the bucket is partial. */
function BucketTooltip({ active, payload }: { active?: boolean; payload?: { payload: ChartRow }[] }) {
  if (!active || !payload?.length) return null;
  const row = payload[0].payload;
  return (
    <div className="chart-tip">
      <strong>{row.label}</strong>
      <div>{formatCount(row.calls)} {row.calls === 1 ? "call" : "calls"}</div>
      {row.partial && <div className="chart-tip-note">Partial: only part of this period is in the selected range or the data so far</div>}
    </div>
  );
}

/**
 * Calls over time. Each call is placed in the hour or day of its own office's local time, so the axis is local time.
 * Partial buckets, where only part of the period is in the selected range or the data, are hatched and named in the key. A table view lists
 * every bucket, so the numbers do not depend on reading the chart.
 */
export function VolumeChart({ timeseries, onGranularity }: Props) {
  const granularity = timeseries.granularity as "hour" | "day";
  const rows = toChartData(timeseries);
  const anyPartial = rows.some((r) => r.partial);
  return (
    <section className="viz" aria-label="Calls over time">
      <div className="table-head">
        <h2>Calls over time</h2>
        <div role="group" aria-label="Bucket size" className="segmented">
          <button type="button" aria-pressed={granularity === "hour"} onClick={() => onGranularity("hour")}>Hourly</button>
          <button type="button" aria-pressed={granularity === "day"} onClick={() => onGranularity("day")}>Daily</button>
        </div>
      </div>
      <ResponsiveContainer width="100%" height={260}>
        <BarChart data={rows} margin={{ top: 8, right: 8, bottom: 28, left: 0 }} barCategoryGap={2}>
          <defs>
            <pattern id="partial-hatch" patternUnits="userSpaceOnUse" width="6" height="6" patternTransform="rotate(45)">
              <rect width="6" height="6" fill="#ffffff" />
              <rect width="3" height="6" fill="var(--series-1)" />
            </pattern>
          </defs>
          <CartesianGrid vertical={false} stroke="var(--grid)" strokeWidth={1} />
          <XAxis dataKey="label" minTickGap={28} tick={{ fill: "var(--axis-text)", fontSize: 12 }} tickLine={false}
            axisLine={{ stroke: "var(--grid)" }} label={{ value: "Local time (each call in its own office's time zone)", position: "insideBottom", offset: -18, fill: "var(--axis-text)", fontSize: 12 }} />
          <YAxis allowDecimals={false} tick={{ fill: "var(--axis-text)", fontSize: 12 }} tickLine={false} axisLine={false} width={44} />
          <Tooltip content={<BucketTooltip />} cursor={{ fill: "var(--grid)", opacity: 0.5 }} />
          <Bar dataKey="calls" maxBarSize={24} radius={[4, 4, 0, 0]} isAnimationActive={false}>
            {rows.map((r) => <Cell key={r.start} fill={r.partial ? "url(#partial-hatch)" : "var(--series-1)"} />)}
          </Bar>
        </BarChart>
      </ResponsiveContainer>
      {anyPartial && (
        <p className="chart-key">
          <span className="swatch swatch-solid" aria-hidden="true" /> Complete period{" "}
          <span className="swatch swatch-hatch" aria-hidden="true" /> Partial period: not all of it is in the selected range or the data so far
        </p>
      )}
      <details>
        <summary>Table view</summary>
        <table className="compact">
          <thead>
            <tr><th scope="col">{granularity === "hour" ? "Hour" : "Day"} (local)</th><th scope="col" className="num">Calls</th><th scope="col">Period</th></tr>
          </thead>
          <tbody>
            {rows.map((r) => (
              <tr key={r.start}><th scope="row">{r.label}</th><td className="num">{formatCount(r.calls)}</td><td>{r.partial ? "Partial" : "Complete"}</td></tr>
            ))}
          </tbody>
        </table>
      </details>
    </section>
  );
}
