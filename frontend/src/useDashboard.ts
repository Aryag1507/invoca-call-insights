import { useEffect, useState } from "react";
import { fetchDashboard, fetchMeta, type Dashboard, type Meta } from "./api";

/** Loads `/api/meta` once on mount. Returns the metadata, or an error message if the request failed. */
export function useMeta() {
  const [meta, setMeta] = useState<Meta | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    fetchMeta(controller.signal).then(setMeta, (e: unknown) => {
      if (!controller.signal.aborted) setError(e instanceof Error ? e.message : String(e));
    });
    return () => controller.abort();
  }, []);

  return { meta, error };
}

/**
 * Fetches the dashboard for one query string (clock instant, range and filters). Latest request wins, and the previous
 * result stays on screen while the next one loads. A `null` query (an invalid custom range) fetches nothing and keeps
 * what is on screen. `reload` refetches the same query, used to retry after a failure.
 */
export function useDashboard(query: string | null) {
  const [data, setData] = useState<Dashboard | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [nonce, setNonce] = useState(0);

  useEffect(() => {
    if (query === null) return;
    const controller = new AbortController();
    setError(null);
    fetchDashboard(query, controller.signal).then(
      (d) => {
        if (controller.signal.aborted) return;
        setData(d);
      },
      (e: unknown) => {
        if (!controller.signal.aborted) setError(e instanceof Error ? e.message : String(e));
      },
    );
    return () => controller.abort();
  }, [query, nonce]);

  return { data, error, reload: () => setNonce((n) => n + 1) };
}
