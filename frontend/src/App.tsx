import { ChannelOutcomes } from "./ChannelOutcomes";
import { KpiStrip } from "./KpiStrip";
import { useDashboard } from "./useDashboard";

export function App() {
  const { data, error } = useDashboard();
  return (
    <main>
      <h1>Call Insights</h1>
      {error && <p role="alert">Could not load the dashboard: {error}</p>}
      {!data && !error && <p>Loading…</p>}
      {data && (
        <>
          <p className="asof">As of {data.asOf} (UTC)</p>
          <KpiStrip kpis={data.kpis} />
          <ChannelOutcomes channels={data.channels} />
        </>
      )}
    </main>
  );
}
