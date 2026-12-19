import { useEffect, useState } from "react";
import {
  SPEEDS, formatClockLabel, indexToMs, msToIndex, parsePickerValue, scrubMax, toPickerValue,
  type ClockAction, type ClockState, type SpeedKey,
} from "./clock";

/** `onPlay` is separate from `dispatch` because starting playback must also restart the caller's tick timer. */
interface Props {
  clock: ClockState;
  onPlay: () => void;
  dispatch: (a: ClockAction) => void;
}

/**
 * Controls for the as-of clock: play/pause, speed, an hourly scrubber, and a UTC date and time picker. The label shows
 * what moment the data is as of, in plain words. A picked time outside the data is rejected with a message and the clock
 * stays where it was; the picker always shows the clock's own time, so it follows the slider and playback. The clock
 * itself lives in the parent and changes through `dispatch`.
 */
export function ClockBar({ clock, onPlay, dispatch }: Props) {
  const [pickerError, setPickerError] = useState<string | null>(null);

  // A rejected pick leaves the clock where it was, so the message stays until the clock moves (slider, play, or a valid pick).
  useEffect(() => setPickerError(null), [clock.asOfMs]);

  /** Moves the clock to a picked time, or shows why it was rejected. An empty value (a half-edited field) is ignored. */
  function pick(value: string) {
    if (value === "") return;
    const r = parsePickerValue(value, clock.minMs, clock.maxMs);
    if (r.ok) {
      dispatch({ type: "seek", ms: r.ms });
    } else {
      setPickerError(r.message);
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
        <div className="clock-now">
          <div>Data as of: <strong>{formatClockLabel(clock.asOfMs)}</strong></div>
          <div className="hint">Move this to replay the data as it arrived.</div>
        </div>
      </div>
      <input
        className="scrubber"
        type="range"
        aria-label="Scrub the clock"
        aria-valuetext={formatClockLabel(clock.asOfMs)}
        min={0}
        max={scrubMax(clock.minMs, clock.maxMs)}
        step={1}
        value={msToIndex(clock.asOfMs, clock.minMs, clock.maxMs)}
        onChange={(e) => dispatch({ type: "seek", ms: indexToMs(Number(e.target.value), clock.minMs, clock.maxMs) })}
      />
      <div className="clock-row">
        <label>
          Date and time (UTC){" "}
          <input
            type="datetime-local"
            value={toPickerValue(clock.asOfMs)}
            aria-invalid={pickerError !== null}
            aria-describedby={pickerError ? "clock-error" : undefined}
            onChange={(e) => pick(e.target.value)}
          />
        </label>
        {pickerError && <span id="clock-error" role="alert" className="clock-error">{pickerError}</span>}
      </div>
    </section>
  );
}
