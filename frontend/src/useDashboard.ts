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
 * Fetches the dashboard for one clock instant. Latest request wins, and the previous result stays on screen while
 * the next one loads. `reload` refetches the same instant (used to retry after a failure).
 */
export function useDashboard(asOf: string) {
  const [data, setData] = useState<Dashboard | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [nonce, setNonce] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    setError(null);
    fetchDashboard(asOf, controller.signal).then(
      (d) => {
        if (controller.signal.aborted) return;
        setData(d);
      },
      (e: unknown) => {
        if (!controller.signal.aborted) setError(e instanceof Error ? e.message : String(e));
      },
    );
    return () => controller.abort();
  }, [asOf, nonce]);

  return { data, error, reload: () => setNonce((n) => n + 1) };
}
