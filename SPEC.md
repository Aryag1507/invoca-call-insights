# SPEC: Call Insights Dashboard

Status: **approved (2026-12-18).** Scope of this document: *what* we build and *how we know it's right*. Architecture and API live in `PLAN.md`; the decision log lives in `DECISIONS.md`.

Inputs: the assignment brief (not published), `data/*.csv` (unmodified), `scripts/profile_data.py`. All numbers below were computed from the CSVs, not estimated.

---

## 1. Product

**User:** a marketing manager who buys or manages inbound call sources.
**Core question (from the brief):** *which marketing sources bring in the calls that matter?* A manager asks "is paid search working?" before "is Brand Terms working?".
**Problem:** call volume rewards the wrong sources. The manager needs outcome quality and cost efficiency by source, and needs to trust the numbers.

**"Calls that matter" (BR-3):** a call matters if its outcome is `booked` or `qualified_lead`. Two measures follow from it:
- **Qualified-or-better rate** = (`booked` + `qualified_lead`) / calls. The primary quality measure by source.
- **Booked rate** = `booked` / calls. The stricter, revenue-bearing measure.

**Non-goals (MVP):** auth, multi-tenancy, caller-identity features, quarantine table, production hardening, pixel-perfect UI.

## 2. Ranked MVP

Ranking is priority order, highest first.

| Rank | REQ | Title | Origin |
|---|---|---|---|
| 1 | REQ-01 | Current-state data (dedup + as-of) | Data (F1–F5) |
| 2 | REQ-02 | Outcomes by channel | **Brief (required)** |
| 3 | REQ-03 | Calls that matter (qualified-or-better) | **Brief (core question)** |
| 4 | REQ-08 | As-of clock | Ours ("real-time") |
| 5 | REQ-04 | KPI strip | Ours |
| 6 | REQ-05 | Filters | Brief (suggested) |
| 7 | REQ-06 | Volume over time | Brief (suggested) |
| 8 | REQ-07 | Activity feed | Brief (suggested) |
| 9 | REQ-09 | Campaign drill-down | Ours |
| 10 | REQ-10 | Cost per booking and ROAS | Ours |
| (cross-cutting) | REQ-12 | Data validation | Ours |
| (cross-cutting) | REQ-13 | Reproducible and safe delivery | Brief / workflow |

**Post-MVP (not built; listed in the decision summary):** quarantine table, a "recent days still maturing" indicator, location and agent views, hour-of-day heatmap, missed-call recovery, caller-based features.

## 3. Data findings

Reproduce with `python3 scripts/profile_data.py data`.

| File | Rows | Key |
|---|---|---|
| `calls.csv` | 5,411 raw rows, **5,000** unique `call_id` (c_000001 to c_005000, no gaps) | `call_id` (non-unique in file) |
| `campaigns.csv` | 12 (6 channels) | `campaign_id` |
| `locations.csv` | 8 (5 timezones) | `location_id` |

Span: `started_at` 2026-09-01T00:39:12Z to 2026-10-30T02:22:51Z; `updated_at` max 2026-11-01T13:33:15Z.

| # | Finding | Evidence |
|---|---|---|
| F1 | `calls.csv` is an **append-only event log** | 396 call_ids have 2 or 3 rows, which is 411 extra rows (+8.2%). Only `outcome`, `revenue_usd`, `updated_at` ever differ between versions. |
| F2 | Raw counting inflates metrics | Raw: 1,222 booked, $438,616. Deduped: 1,204 booked, $432,894. |
| F3 | Outcomes and revenue arrive late | Pending outcomes resolve 24h to 72h after the call starts (median ~48h). Revenue only goes empty to a value. No resolved outcome ever reverts or changes. |
| F4 | 41 calls (0.8%) are answered but **never resolved** | Spread across all weeks; oldest are 60 days old. |
| F5 | File order is unreliable | For 13 calls the last file row is not the latest `updated_at`. No `updated_at` ties. |
| F6 | Revenue only on `booked` | 1,204 of 1,204 booked have revenue ($89 to $900, median $299). No other outcome has any. |
| F7 | 144 deduped calls (2.9%) have **no campaign** | Tracking numbers +1-555-0190 to 0199 (unmapped). 42 booked, 73 qualified-or-better, $15,138 revenue. |
| F8 | Dataset is in the past | Ends 2026-10-30. A "last 7 days" anchored to wall-clock now would be empty. |
| F9 | Calls arrive 07:00 to 20:00 **office-local** | UTC hourly view smears this into 11:00 to 03:00. |
| F10 | Two campaigns have $0 budget | `cmp_08` (Website - Organic), `cmp_09` (Direct - Listed Number). Budget is a cap, not actual spend. |
| F11 | Caller hash does not behave like a person identity | 834 of 2,040 callers hit more than one office; outcome rates flat by call number; 66 of 1,055 missed/voicemail rows saw a same-caller call within 24h. (Inference, not proof.) |
| F12 | **Booked rate and qualified-or-better rate rank sources differently** | Social: 14.7% booked but 39.5% qualified-or-better; booked-only understates it. |

**Verified clean:** all timestamps parse (ISO, UTC); `duration_seconds = ended_at - started_at` on every row; every `campaign_id` and `location_id` resolves; `marketing_channel` matches the campaign's channel; `answered=false` implies `missed`/`voicemail`; `answered=true` implies an agent and a non-missed outcome.

## 4. Business rules

- **BR-1 Current state.** At a clock instant `asOf`, a call's state is its version with the greatest `updated_at <= asOf` (ties: later file position wins). A call with no version at or before `asOf` does not exist yet. Dedup is never done by discarding history.
- **BR-2 Pending.** An empty outcome is `pending` (unknown), never imputed, shown as its own category, and counted in every denominator.
- **BR-3 Calls that matter.** `booked` and `qualified_lead`. See section 1.
- **BR-4 Revenue.** `revenue_usd` is **booked revenue** only and labeled so. `qualified_lead` has no dollar value.
- **BR-5 Unattributed.** `campaign_id` NULL stays NULL and is displayed as "Unattributed". It is included in channel totals and outcome counts, and excluded from cost per booking and ROAS (no spend).
- **BR-6 Clock.** Every number on screen is computed as of one clock instant. The default is the dataset's latest `updated_at` (final state). Moving the clock forward makes new calls and late outcomes appear; pausing is the static view.
- **BR-7 Time.** The date-range filter applies to the call's `started_at` instant. Hourly and daily views bucket each call by its **own office's local time** (IANA zone rules, no fixed offsets) and are labeled "local time".
- **BR-8 Efficiency.**
  - `spend = daily_budget_usd x window length in days`, where the window ends at `min(to, asOf)`. It assumes each campaign spends its full daily budget every day, so it is a budget-based estimate and is labeled so. Bookings and revenue are real; only the cost side is modelled.
  - `cost per booking = spend / attributed bookings` (**primary**). `ROAS = attributed booked revenue / spend` (**secondary**).
  - Spend of $0 gives **n/a** for both figures (there is nothing to divide by). Zero bookings gives **n/a** for cost per booking, and a ROAS of 0.00x when there is spend. Neither is ever infinity.
- **BR-9 Metric definitions** (current-state calls matching the filters): answer rate = answered / calls; booked rate = booked / calls; qualified-or-better rate = (booked + qualified_lead) / calls; outcome share = outcome calls / calls.
- **BR-10 Activity feed.** The feed is a stream of **events**, newest first by event time. Events with the same time are ordered by `call_id`, highest first, then by event type (**Outcome resolved** before **Call received**). Event time is always the moment the system recorded the event (`updated_at`), so new events always arrive at the top as the clock advances. Two event types:
  - **Call received:** event time = `updated_at` of the call's first version, which is when the call exists as of the clock (BR-1): a median ~15s after the call ends, never more than 30s. The row also shows the call's `started_at`. It shows the call's current state (BR-1), so a pending call updates in place when its outcome resolves.
  - **Outcome resolved:** event time = `updated_at` of the first version with a non-empty outcome, and only for calls whose earlier visible version was pending. Calls whose first record already has an outcome produce no such event. The row shows the new outcome and any revenue.
  - Events obey the filters. Reality check on the data: 311 calls produce an outcome-resolved event; the other 4,689 do not.

## 5. Requirements and acceptance criteria

**Reference states used by the criteria**
- **FINAL:** `asOf` = 2026-11-01T13:33:15Z, no other filters.
- **W60:** `from` = 2026-09-01T00:00:00Z, `to` = 2026-10-31T00:00:00Z (exactly 60 days), `asOf` = FINAL.
- Every criterion is verified by a test; the REQ to test map is built in `PLAN.md`.

### REQ-01 Current-state data
*Source: BR-1, BR-2; F1–F5.*
- **AC-01.1** At FINAL, total calls = **5,000** (not 5,411). Outcome counts: not_qualified 1,620; booked 1,204; qualified_lead 1,080; missed 686; voicemail 369; **pending 41**.
- **AC-01.2** At FINAL, total booked revenue = **$432,894**.
- **AC-01.3** At `asOf` 2026-10-08T00:00:00Z total calls = **3,069** and call `c_000021` is `pending` with no revenue. At `asOf` 2026-10-11T00:00:00Z total = **3,374** and `c_000021` is `booked` with **$179**.
- **AC-01.4** At `asOf` 2026-09-15T00:00:00Z total calls = **1,175**, of which **17** are pending.
- **AC-01.5** An `asOf` before the first version of any call returns 0 calls, not an error.
- **AC-01.6** At sampled `asOf` values every 6 hours, from the earliest `updated_at` to FINAL (inclusive), no `call_id` is counted twice and the total equals the number of distinct calls with a version at or before that `asOf`.

### REQ-02 Outcomes by channel *(brief: required)*
- **AC-02.1** For each channel the page shows counts for all six states (booked, qualified_lead, not_qualified, missed, voicemail, pending). Within a channel the six counts sum to its call total; across channels they sum to 5,000 at FINAL.
- **AC-02.2** At FINAL, channel call and booked counts are: paid_search 2,344 / 556; organic 733 / 201; social 613 / 90; direct 532 / 171; referral 454 / 145; display 324 / 41.
- **AC-02.3** A toggle shows counts or % of the channel's calls. Pending is included in the denominator.

### REQ-03 Calls that matter *(brief: core question)*
*Source: BR-3, BR-9; F12.*
- **AC-03.1** For each channel (and each campaign, REQ-09) the page shows the **qualified-or-better rate** next to the booked rate.
- **AC-03.2** At FINAL the qualified-or-better rate (count) is: referral **52.6%** (239/454); direct **50.4%** (268/532); organic **49.1%** (360/733); paid_search **45.6%** (1,069/2,344); social **39.5%** (242/613); display **32.7%** (106/324).
- **AC-03.3** At FINAL the overall qualified-or-better rate is **45.7%** (2,284/5,000).
- **AC-03.4** Channels can be sorted by the qualified-or-better rate and by the booked rate.
- **AC-03.5** Pending calls count in the denominator and never in the numerator.

### REQ-04 KPI strip
- **AC-04.1** At FINAL with the **All time** range (no date filter), the strip shows: total calls **5,000**; answer rate **78.9%**; booked rate **24.1%** (1,204); qualified-or-better rate **45.7%**; booked revenue **$432,894** (labeled "booked revenue").
- **AC-04.2** The strip recomputes on every filter and clock change.

### REQ-05 Filters
- **AC-05.1** The user can filter by date range, by channel or campaign (including "Unattributed"), and by outcome (including pending). Filters combine with AND.
- **AC-05.2** One filter state drives every panel (KPIs, outcome chart, volume chart, efficiency table, feed); no panel shows unfiltered data.
- **AC-05.3** At FINAL, the date range 2026-10-01T00:00Z to 2026-10-08T00:00Z gives **550** calls, **129** booked, **241** qualified-or-better.
- **AC-05.4** At FINAL, channel = paid_search gives 2,344 calls; outcome = booked gives 1,204 calls; the two together give 556.
- **AC-05.5** A filter combination with no matches shows an explicit empty state, not zeros that look like data.

### REQ-06 Volume over time
- **AC-06.1** The user can switch between hourly and daily views. The page opens on the **Last 7 days** preset (a rolling 7x24h window ending at `min(asOf, last call start)`); **All time** and a custom range (two UTC dates, the end day included) are also offered. The API treats a missing range as all time. The chart opens hourly for ranges up to 14 days and daily for longer or open-ended ones; the user can switch, and the choice holds until the date range changes.
- **AC-06.2** Each call is bucketed by its own office's local time (BR-7). The same UTC instant in `loc_05` (America/Denver) and `loc_06` (America/Phoenix) falls into different local hours during DST.
- **AC-06.3** For any date range, the sum of bucket counts equals the filtered call total.
- **AC-06.4** The axis is labeled as local time. A bucket is marked partial if, in any office's time zone, its local interval starts before the first call or before the selected range starts, or ends after `asOf` or after the selected range ends. A range end at or past the last call (as the **All time** preset sends) cuts nothing. At FINAL, local day 2026-08-31 (5 calls) is partial; local days end on 2026-10-29 (2026-10-30 exists only as a UTC date, with 9 calls).

### REQ-07 Activity feed
*Source: BR-10; F3.*
- **AC-07.1** The feed shows events (BR-10) newest first by event time. Each row shows the event type (**Call received** or **Outcome resolved**), the local event time, the call's local start time, office, channel, campaign (or Unattributed), outcome (`pending` when unknown), revenue and the call ID (the key for finding the call in its source system). Call-received rows also show duration.
- **AC-07.2** When the clock advances, new events appear without reloading. At `asOf` 2026-10-10T18:56:00Z the newest **Outcome resolved** event is `c_000021`: booked, **$179**, event time 2026-10-10T18:55:34Z. At `asOf` 2026-10-10T18:55:00Z that event is absent and `c_000021` is still pending.
- **AC-07.3** Over the whole dataset there are **311** Outcome-resolved events, one per call that was first pending and later resolved, and none for calls whose first record already had an outcome. A call that resolves produces exactly one such event.
- **AC-07.4** The feed obeys the filters (REQ-05): an event is shown only if its call matches the outcome, channel/campaign and date filters.
- **AC-07.5** As the clock advances, every newly visible event has an event time at or after every event already visible, so events never slot in below existing rows. This holds for every filter except the outcome filter: with an outcome filter on, a call that starts to match (for example, a pending call that resolves to `booked`) can bring its older "Call received" row in below newer rows. Its "Outcome resolved" row still lands on top.

### REQ-08 As-of clock *(brief: "real-time")*
- **AC-08.1** The user can play, pause and scrub the clock between the dataset's earliest and latest `updated_at`. The default is FINAL.
- **AC-08.2** Moving the clock from 2026-10-08T00:00Z to 2026-10-11T00:00Z changes total calls from 3,069 to 3,374 without reloading the page.
- **AC-08.3** Pausing freezes every number. Resuming continues from the paused instant.
- **AC-08.4** The clock can be set with a date and time picker (UTC). Values outside the dataset's earliest and latest `updated_at` are rejected in the UI with a clear message, and the clock does not move. The API itself accepts any parseable `asOf` (see AC-01.5).

### REQ-09 Campaign drill-down
- **AC-09.1** Selecting a channel shows its campaigns, plus an **Unattributed** row where unattributed calls exist. Campaign calls sum to the channel total.
- **AC-09.2** At FINAL, Unattributed overall is **144** calls, **42** booked, **73** qualified-or-better, $15,138 revenue.
- **AC-09.3** Unattributed calls are included in channel totals (REQ-02) and excluded from efficiency (REQ-10).

### REQ-10 Cost per booking and ROAS
*Source: BR-8; F10.*
- **AC-10.1** Cost per booking is the primary figure, with ROAS shown beside it as secondary. The headers read "Spend at full budget", "Cost per booking at full budget" and "ROAS at full budget", and a note and the header hover text call them a "budget-based estimate" that assumes each campaign spends its full daily budget every day.
- **AC-10.2** In W60 (60 days): `cmp_11` Referral - Review Sites costs **$34.78** per booking (ROAS 9.86); `cmp_07` Display - Retargeting costs **$257.14** (ROAS 1.37).
- **AC-10.3** In W60 at channel level (attributed calls only): referral **$39.13** (ROAS 9.07); paid_search **$106.91** (3.31); social **$133.33** (2.72); display **$234.15** (1.70).
- **AC-10.4** `cmp_08`, `cmp_09`, and the organic and direct channels show **n/a**, not $0 or infinity.
- **AC-10.5** Spend scales with the window: a 30-day window has half the spend of a 60-day window for the same campaign.
- **AC-10.6** Unattributed calls contribute to neither spend nor bookings in these figures.

### REQ-12 Data validation
- **AC-12.1** On load, the system checks: fixed fields never change across versions of a call; versions never regress; `answered=false` implies `missed`/`voicemail`; `answered=true` implies an agent; revenue only on `booked`; `duration_seconds = ended_at - started_at`; every `campaign_id` and `location_id` resolves; channel matches the campaign's channel.
- **AC-12.2** On the supplied data every check passes (0 violations), and the count of violations per check is logged.
- **AC-12.3** A test with deliberately corrupted input proves each check can fail.
- **AC-12.4** The original CSV files are never modified.

### REQ-13 Reproducible and safe delivery
- **AC-13.1** From a fresh clone, the README's steps start the app and show the dashboard.
- **AC-13.2** The assignment brief and any secrets are not in the repo or its history.
- **AC-13.3** The README contains the decision summary and AI spend (and how it was measured).

## 6. Assumptions and open questions

1. **Resolved (approved):** "calls that matter" = booked + qualified_lead (BR-3); pending counts in every denominator (BR-2). The feed is an activity feed of call-received and outcome-resolved events, ordered by when each was recorded (BR-10).
2. **Feed span.** A 50-event feed covers about 5 to 6 hours at the late-afternoon UTC peak, and 6 to 9 hours overnight (UTC), but up to ~19 hours early in the business day, when the window reaches back across the night. Overall the median is ~11h (range ~3h to ~41h), because calls only arrive during office hours. This doesn't affect correctness, since a resolved outcome is its own event and surfaces at the top when it lands. It only affects how much history the feed shows.
3. **Spend window.** Spend is prorated on a continuous 24h window ending at `min(to, asOf)`. Calendar days would depend on a timezone that campaigns don't have.
4. **Date filter vs. local buckets.** Filtering is on UTC instants while charts bucket in local time, so the first and last buckets of a range can look partial.
5. **Default range** is the Last 7 days preset, anchored at `min(asOf, last call start)`, so scrubbing the clock moves the window. The AC numbers at FINAL use All time unless an AC names a range.
6. **AC numbers** in REQ-01, 02, 03, 05 and 10 were computed from the CSVs in discovery. They'll be re-derived independently by script before tests rely on them (numbers cross-checked against the profiling script).
