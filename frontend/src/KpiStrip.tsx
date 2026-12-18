import type { Kpis } from "./api";
import { KPI_LABELS, formatCount, formatMoney, formatPercent } from "./format";

export function KpiStrip({ kpis }: { kpis: Kpis }) {
  const tiles: [string, string, string?][] = [
    [KPI_LABELS.calls, formatCount(kpis.calls)],
    [KPI_LABELS.answerRate, formatPercent(kpis.answerRate)],
    [KPI_LABELS.bookedRate, formatPercent(kpis.bookedRate), `${formatCount(kpis.bookedCount)} booked`],
    [KPI_LABELS.qualifiedOrBetterRate, formatPercent(kpis.qualifiedOrBetterRate)],
    [KPI_LABELS.bookedRevenue, formatMoney(kpis.bookedRevenue)],
  ];
  return (
    <section className="kpis" aria-label="Key figures">
      {tiles.map(([label, value, detail]) => (
        <div className="kpi" key={label}>
          <div className="kpi-value">{value}</div>
          <div className="kpi-label">{label}</div>
          {detail && <div className="kpi-detail">{detail}</div>}
        </div>
      ))}
    </section>
  );
}
