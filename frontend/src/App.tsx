import { useEffect, useReducer, useRef, useState } from "react";
import type { Meta } from "./api";
import { ActivityFeed } from "./ActivityFeed";
import { ChannelOutcomes } from "./ChannelOutcomes";
import { ClockBar } from "./ClockBar";
import { FilterBar } from "./FilterBar";
import { clockReducer, initClock } from "./clock";
import { KpiStrip } from "./KpiStrip";
import { DEFAULT_FILTERS, buildQuery, customRange, defaultGranularity, presetRange, type FilterState, type Range } from "./query";
import { useDashboard, useMeta } from "./useDashboard";
import { VolumeChart } from "./VolumeChart";

/** Pause between a response arriving and the next playback tick. */
const TICK_DELAY_MS = 250;

/**
 * The dashboard for one loaded `meta`: owns the clock and the playback loop.
 *
 * Playback sends one request per tick and schedules the next tick only after that request's response arrived
 so requests never pile up. A failed request pauses playback; pressing Play retries. If the figures
 * on screen are older than the clock instant after a failure, a notice says so, because numbers must never silently
 * belong to a different instant than the label above them.
 */
function Dashboard({ meta }: { meta: Meta }) {
  const [clock, dispatch] = useReducer(clockReducer, undefined, () =>
    initClock(Date.parse(meta.clock.min), Date.parse(meta.clock.max)),
  );
  const [filters, setFilters] = useState<FilterState>(DEFAULT_FILTERS);
  // null until the user picks Hourly or Daily; then their choice holds until the date range changes.
  const [granularityChoice, setGranularityChoice] = useState<"hour" | "day" | null>(null);

  // One request per change: the clock instant, the range (presets roll with the clock) and every filter go together.
  const dataStartMs = Date.parse(meta.dataStart);
  let range: Range = { from: null, to: null };
  let rangeError: string | null = null;
  if (filters.range === "custom") {
    const c = customRange(filters.customFrom, filters.customTo, dataStartMs);
    if (c.ok) range = c.range;
    else rangeError = c.message;
  } else {
    range = presetRange(filters.range, clock.asOfMs, dataStartMs, Date.parse(meta.dataEnd));
  }
  const granularity = granularityChoice ?? defaultGranularity(range);
  const query = rangeError ? null : buildQuery(clock.asOfMs, range, filters, granularity);
  const changeFilters = (next: FilterState) => {
    if (next.range !== filters.range || next.customFrom !== filters.customFrom || next.customTo !== filters.customTo) {
      setGranularityChoice(null);
    }
    setFilters(next);
  };
  const { data, error, reload } = useDashboard(query);
  const lastTick = useRef(0);

  // One request per tick: the next tick is scheduled only after the response for the current instant arrived.
  // Pausing freezes the clock; a response already in flight may still land, and it carries the paused instant's
  // figures, so what is on screen always settles on the paused label.
  const loaded = data !== null && Date.parse(data.asOf) === clock.asOfMs;

  // A failed request would otherwise leave the clock "playing" with no tick ever scheduled again.
  useEffect(() => {
    if (error && clock.playing) dispatch({ type: "pause" });
  }, [error, clock.playing]);
  useEffect(() => {
    if (!clock.playing || !loaded) return;
    const id = setTimeout(() => {
      const now = performance.now();
      dispatch({ type: "advance", elapsedMs: now - lastTick.current });
      lastTick.current = now;
    }, TICK_DELAY_MS);
    return () => clearTimeout(id);
  }, [clock.playing, clock.asOfMs, loaded]);

  return (
    <>
      <ClockBar
        clock={clock}
        // Any user action restarts the tick timer, so time spent dragging or paused is never charged to the clock.
        dispatch={(a) => {
          lastTick.current = performance.now();
          dispatch(a);
        }}
        onPlay={() => {
          lastTick.current = performance.now();
          if (error) reload();
          dispatch({ type: "play" });
        }}
      />
      <FilterBar meta={meta} filters={filters} onChange={changeFilters} rangeError={rangeError} />
      {error && <p role="alert">Could not load the dashboard: {error}</p>}
      {error && data && !loaded && (
        <p className="stale">Showing the last figures loaded (as of {data.asOf}), not the clock instant above.</p>
      )}
      {!data && !error && <p>Loading…</p>}
      {data && data.kpis.calls === 0 && (
        <p role="status" className="empty-state">
          No calls match these filters at this clock time. Widen the date range, clear a filter, or move the clock forward.
        </p>
      )}
      {data && data.kpis.calls > 0 && (
        <>
          <KpiStrip kpis={data.kpis} />
          <VolumeChart timeseries={data.timeseries} onGranularity={setGranularityChoice} />
          <ChannelOutcomes channels={data.channels} />
          <ActivityFeed feed={data.feed} />
        </>
      )}
    </>
  );
}

/** Page root: loads `/api/meta` (the clock bounds) and then renders the dashboard. */
export function App() {
  const { meta, error } = useMeta();
  return (
    <main>
      <h1>Call Insights</h1>
      {error && <p role="alert">Could not load the dashboard: {error}</p>}
      {!meta && !error && <p>Loading…</p>}
      {meta && <Dashboard meta={meta} />}
    </main>
  );
}
