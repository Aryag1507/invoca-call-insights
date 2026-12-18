import type { ChannelRow } from "./api";
import { OUTCOME_LABELS, channelLabel, formatCount, type Outcome } from "./format";

const OUTCOMES = Object.keys(OUTCOME_LABELS) as Outcome[];

/**
 * Outcomes by channel: one row per channel with its call total and a count for each of the six outcome
 * states, pending included, so a row always adds up to its total.
 */
export function ChannelOutcomes({ channels }: { channels: ChannelRow[] }) {
  return (
    <section>
      <h2>Outcomes by channel</h2>
      <table>
        <thead>
          <tr>
            <th scope="col">Channel</th>
            <th scope="col" className="num">Calls</th>
            {OUTCOMES.map((o) => (
              <th scope="col" className="num" key={o}>{OUTCOME_LABELS[o]}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {channels.map((ch) => (
            <tr key={ch.channel}>
              <th scope="row">{channelLabel(ch.channel)}</th>
              <td className="num">{formatCount(ch.calls)}</td>
              {OUTCOMES.map((o) => (
                <td className="num" key={o}>{formatCount(ch.outcomes[o])}</td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
