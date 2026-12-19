# DECISIONS

The consequential choices only. Smaller ones (tie-breakers, slider step, API details) live in `PLAN.md` or the code. Spec-changing decisions also update `SPEC.md`.

## Decisions

**D-01 Stack: Java/Spring Boot, H2 in-memory, React/Vite/TypeScript/Recharts**
Instead of Postgres or a Node backend. H2 loads the CSVs at startup, has typed timestamps and window functions, needs no setup and isolates tests; the SQL stays Postgres-portable. Revisit for persistent data or more than one user: move to Postgres.

**D-02 "Real-time" is a replayable as-of clock**
Instead of wall-clock "now" (the data ends 2026-10-30, so it would be empty), shifting the dates to today (fake), or a static report. The client sends `asOf` on every request; the server stays stateless. Late outcomes appear on their own as the clock moves, and pausing gives the static view. Revisit if there were a live feed: use real now.

**D-03 Keep every version of a call and dedup at query time**
Instead of deduping at load or "last row in the file wins". The file is an append-only event log, and for 13 calls the last row is not the latest `updated_at`. The clock also needs the history. Current state = latest `updated_at <= asOf`, tie broken by file position. Revisit at larger volume: materialize the current state.

**D-04 Count calls, not rows; pending stays pending**
Instead of counting raw rows (1,222 booked, $438,616) or dropping/guessing unresolved outcomes. Deduped it is 1,204 booked, $432,894. An empty outcome is its own "pending" category and counts in every denominator, so rates never look better than they are.

**D-05 "Calls that matter" = booked + qualified_lead**
Instead of booked only. The qualified-or-better rate is shown next to the booked rate. Booked-only understates sources like social (14.7% booked, 39.5% qualified-or-better) and the brief's question is which sources bring valuable calls. Revisit if the business defines "qualified" differently.

**D-06 Hourly and daily views use each office's local time**
Instead of UTC. Calls arrive 07:00 to 20:00 office-local; UTC smears that into 11:00 to 03:00 and hides the daily rhythm. Uses real zone rules (`java.time`), not fixed offsets. Revisit if the business runs in one time zone.

**D-07 One filter state and one `/api/dashboard` call drive every panel**
Instead of per-panel filters or four endpoints. Every number on screen is one consistent snapshot of one clock instant and one filter set. The page opens on "Last 7 days", anchored to the end of the data, with "All time" beside it. The API treats a missing range as all time. Revisit if payloads get large.

**D-08 The feed is a stream of events ordered by when they were recorded**
Instead of a list of calls ordered by start time. Outcomes arrive 24h to 72h after a call, so a call-only feed would almost never show a resolution. Ordering by `started_at` would also put 14.4% of rows below newer ones. Events: "Call received" and "Outcome resolved".

**D-09 Feed rule with an outcome filter: filter on the call's current state**
Instead of filtering on the state at each event's own version, which would show rows that contradict the filter. The cost: with an outcome filter on, a call that starts to match can bring an older "Call received" row in below newer rows. Everything else stays strictly newest-on-top. Revisit if this confuses users.

**D-10 "Unattributed" is its own row, in channel totals, out of efficiency**
Instead of dropping calls with no campaign. Dropping them would under-report revenue by 3.5% ($15,138 of $432,894). They have no budget, so they can't have a cost per booking.

**D-11 Cost per booking is primary, ROAS secondary, both labeled "at full budget" and "budget-based estimate"**
Instead of ROAS only or "actual spend" (we don't have it). The data holds a daily budget, not spend, so spend = budget x days in the window, which assumes each campaign spends its full budget every day. Bookings and revenue are real; only the cost side is modelled, so the headers say "at full budget" (a bare "est." tag did not say which way the error runs) and a note adds that comparing campaigns assumes a similar share of budget used. Cost per booking is n/a with no spend or no bookings. ROAS is n/a with no spend and 0.00x with spend but no bookings. Never $0 or infinity. Revisit when real spend data exists.

**D-12 Numbers are cross-checked by an independent script, not just by app tests**
Instead of tests that only re-run the app's own logic. `scripts/profile_data.py` (pandas, raw CSVs, no app code) asserts every AC number, plus the filter combinations and local-time buckets that the Java tests also hard-code, so the numbers can be re-derived at any time. A few anchors were checked by hand in the raw rows (`c_000021`: pending 2026-10-07T22:23:33Z, then booked $179.00 at 2026-10-10T18:55:34Z). Limit: the script and the app share our reading of the rules.

**D-13 Deliberately not built: caller-based features, quarantine table, maturity indicator, browser E2E tests**
The caller hash doesn't behave like a person (834 of 2,040 callers hit more than one office). The data validated clean, so a quarantine table would be empty; we log violation counts and fail tests instead. A "recent days still maturing" note was dropped as not needed: outcomes arrive one to three days late, and the Pending count already shows what has not resolved yet. Browser automation costs more than it adds here; UI checks are manual with screenshots. Revisit after the MVP.
