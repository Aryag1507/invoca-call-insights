import type { FeedRow } from "./api";
import { OUTCOME_LABELS, channelLabel, formatDuration, formatLocalTime, formatMoney } from "./format";

const TYPE_LABELS = { call_received: "Call received", outcome_resolved: "Outcome resolved" } as const;

/**
 * The newest activity events, newest first: a call being received, or a pending call's outcome arriving. Each row shows
 * both times in the office's own time zone, the office, channel and campaign (or Unattributed), the call's current
 * outcome and revenue, the call length on "Call received" rows, and the call ID, the key for finding the call in the
 * source system. New events appear at the top as the clock advances.
 * The list scrolls inside its own keyboard-focusable box so it never pushes the rest of the page around. While the clock
 * plays, rows keep their identity (the key is call plus event type) and new ones are added at the top.
 */
export function ActivityFeed({ feed }: { feed: FeedRow[] }) {
  return (
    <section aria-label="Activity feed">
      <h2>Activity feed</h2>
      {feed.length === 0 ? (
        <p className="empty-note">No events yet at this clock time with these filters.</p>
      ) : (
        <>
          <p className="feed-caption">Newest {feed.length} events, newest first.</p>
          <div className="feed-scroll" role="region" aria-label="Newest events" tabIndex={0}>
            <table className="compact">
              <thead>
                <tr>
                  <th scope="col">Event</th>
                  <th scope="col">Event time (local)</th>
                  <th scope="col">Call started (local)</th>
                  <th scope="col">Office</th>
                  <th scope="col">Channel</th>
                  <th scope="col">Campaign</th>
                  <th scope="col">Outcome</th>
                  <th scope="col" className="num">Revenue</th>
                  <th scope="col" className="num">Duration</th>
                  <th scope="col">Call ID</th>
                </tr>
              </thead>
              <tbody>
                {feed.map((e) => (
                  <tr key={`${e.callId}/${e.type}`} data-call={e.callId}>
                    <th scope="row">{TYPE_LABELS[e.type] ?? e.type}</th>
                    <td className="t">{formatLocalTime(e.eventTime, e.timezone)}</td>
                    <td className="t">{formatLocalTime(e.startedAt, e.timezone)}</td>
                    <td>{e.officeName}</td>
                    <td>{channelLabel(e.channel)}</td>
                    <td>{e.campaignName ?? "Unattributed"}</td>
                    <td>{OUTCOME_LABELS[e.outcome] ?? e.outcome}</td>
                    <td className="num">{e.revenueUsd === null ? "" : formatMoney(e.revenueUsd)}</td>
                    <td className="num">{e.type === "call_received" ? formatDuration(e.durationSeconds) : ""}</td>
                    <td className="call-id">{e.callId}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </>
      )}
    </section>
  );
}
