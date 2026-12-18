import { useState } from "react";
import {
  SPEEDS, formatInstant, indexToMs, msToIndex, parseTypedAsOf, scrubMax,
  type ClockAction, type ClockState, type SpeedKey,
} from "./clock";

/** `onPlay` is separate from `dispatch` because starting playback must also restart the caller's tick timer. */
interface Props {
  clock: ClockState;
  onPlay: () => void;
  dispatch: (a: ClockAction) => void;
}

/**
 * Controls for the as-of clock: play/pause, speed, an hourly scrubber, and a typed ISO "jump to" box that
 * rejects instants outside the data with a message. It owns only the text and error of the typed box; the clock
 * itself lives in the parent and changes through `dispatch`.
 */
export function ClockBar({ clock, onPlay, dispatch }: Props) {
  const [typed, setTyped] = useState("");
  const [typedError, setTypedError] = useState<string | null>(null);

  /** Validates the typed text; on success moves the clock there, otherwise shows why it was rejected. */
  function applyTyped() {
    const r = parseTypedAsOf(typed, clock.minMs, clock.maxMs);
    if (r.ok) {
      setTypedError(null);
      setTyped("");
      dispatch({ type: "seek", ms: r.ms });
    } else {
      setTypedError(r.message);
    }
  }

  return (
    <section className="clock" aria-label="As-of clock">
      <div className="clock-row">
        <button type="button" onClick={() => (clock.playing ? dispatch({ type: "pause" }) : onPlay())}>
          {clock.playing ? "Pause" : "Play"}
        </button>
        <label>
          Speed{" "}
          <select value={clock.speed} onChange={(e) => dispatch({ type: "setSpeed", speed: e.target.value as SpeedKey })}>
            {(Object.keys(SPEEDS) as SpeedKey[]).map((k) => (
              <option key={k} value={k}>{k} of data per second</option>
            ))}
          </select>
        </label>
        <div className="clock-now">As of <strong>{formatInstant(clock.asOfMs)}</strong> (UTC)</div>
      </div>
      <input
        className="scrubber"
        type="range"
        aria-label="Scrub the clock"
        aria-valuetext={formatInstant(clock.asOfMs)}
        min={0}
        max={scrubMax(clock.minMs, clock.maxMs)}
        step={1}
        value={msToIndex(clock.asOfMs, clock.minMs, clock.maxMs)}
        onChange={(e) => dispatch({ type: "seek", ms: indexToMs(Number(e.target.value), clock.minMs, clock.maxMs) })}
      />
      <div className="clock-row">
        <label>
          Jump to{" "}
          <input
            type="text"
            size={24}
            placeholder="2026-10-08T00:00:00Z"
            value={typed}
            aria-invalid={typedError !== null}
            aria-describedby={typedError ? "clock-error" : undefined}
            onChange={(e) => {
              setTyped(e.target.value);
              setTypedError(null);
            }}
            onKeyDown={(e) => e.key === "Enter" && applyTyped()}
          />
        </label>
        <button type="button" onClick={applyTyped}>Go</button>
        {typedError && <span id="clock-error" role="alert" className="clock-error">{typedError}</span>}
      </div>
    </section>
  );
}
