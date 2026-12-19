# PLAN: Call Insights Dashboard

Status: **approved (2026-12-18).** Scope: *how* we build it. Requirements live in `SPEC.md`, choices and reasons in `DECISIONS.md`.

## 1. Environment facts (checked on the dev machine, 2026-12-18)
- `java` on PATH is JDK 21; `mvn` 3.9.16 runs on JDK 26 (Homebrew). Target Java 21 (`maven.compiler.release=21`) and run Maven with `JAVA_HOME` set to JDK 21. Ship the Maven wrapper (`mvnw`).
- Node is 16.17, too old for current Vite. Pin Node 22 in `.nvmrc` and `engines` (not strict). Upgrading the local Node is the first task of M1.
- Spring Boot: latest stable line that supports JDK 21. Verify the version in M1, don't assume it.
- Python 3.11 with pandas/numpy for `scripts/profile_data.py`.

## 2. Architecture
```
React (Vite, TS, Recharts) --/api (Vite proxy)--> Spring Boot --JdbcTemplate--> H2 in-memory
 asOf, filters, play state                         stateless; asOf on every request   call_versions, campaigns, locations
                                                    ^ loads data/*.csv at startup (read-only)
```
Repo layout: `backend/` (single Maven module), `frontend/`, `data/` (never modified), `scripts/`, root docs, `README.md` (M7). No external systems. The README architecture diagram derives from this section.

**Backend packages:** `load` (CsvLoader, DataValidator), `store` (CallStateRepository, which also reads the feed through the same filtered current-state scope, and CatalogRepository), `metrics` (pure functions: outcome counts, rates, efficiency, local-time bucketing, maturity; no Spring), `api` (MetaController, DashboardController, DTO records, error handler).

**Data layer.** Tables: `call_versions(row_seq PK, call_id, started_at, ended_at, duration_seconds, caller_hash, tracking_number, campaign_id NULL, channel, location_id, answered, outcome NULL, revenue NUMERIC(10,2) NULL, agent_id NULL, updated_at, is_first_version, is_resolution_version)`, `campaigns`, `locations`. Timestamps are `TIMESTAMP WITH TIME ZONE` in UTC; empty string becomes NULL; all 5,411 rows are kept.
- **Event flags.** `is_first_version` and `is_resolution_version` are computed once at load with window functions ordered by `(updated_at, row_seq)`. A call's versions become visible in that order, so the flags do not depend on `asOf`. `is_resolution_version` = the first version with a non-null outcome, on a call whose first version has a NULL outcome.
- **Current state (BR-1).** `ROW_NUMBER() OVER (PARTITION BY call_id ORDER BY updated_at DESC, row_seq DESC)` over rows with `updated_at <= :asOf`, keep rn = 1. All filters apply AFTER dedup, on the current state.
- **SQL vs Java.** SQL does dedup + filtering and returns the matching current-state rows (at most 5,000). Java `metrics` does counting, rates, spend, bucketing and maturity. One filter path feeds every panel (AC-05.2). Scaling (SQL aggregation, Postgres) goes in the decision summary.
- **Types.** Money is `BigDecimal`. Counts are ints, rates are unrounded doubles, the UI formats. Cost per booking is rounded HALF_UP to 2 dp server-side. `asOf`, `from`, `to` are bound as `Instant`/`OffsetDateTime`, and `user.timezone=UTC` is set in tests and at app start.

**Loader and validator.** commons-csv, loaded in `afterPropertiesSet` of the loader bean so every row is in before the web server accepts a request (an `ApplicationRunner` runs after the server is up and served partial data); an empty `calls.csv` aborts startup; `app.data-dir` defaults to `../data` (Maven runs from `backend/`). CSVs are opened read-only. `DataValidator` runs the REQ-12 checks and returns `Map<check, violationCount>`; counts are logged (WARN if > 0) and startup is not blocked. Check definitions:
- *fixed fields* never differ across versions of a call: `started_at, ended_at, duration_seconds, caller_number_hash, tracking_number, campaign_id, marketing_channel, location_id, answered, agent_id`.
- *no regression* across versions ordered by `(updated_at, row_seq)`: a non-empty outcome never becomes empty or different, revenue never disappears or changes amount. (An "`updated_at` never decreases" clause was dropped: ordering by `updated_at` makes it impossible to fail.) Violations are counted per call for `fixed_fields`, per adjacent version pair for `no_regression`, and per row for the rest.
- `answered=false` implies outcome in (`missed`, `voicemail`); `answered=true` implies a non-empty `agent_id`; revenue only on `booked`; `duration_seconds = ended_at - started_at`; every `campaign_id` (when non-empty) and `location_id` resolves; `marketing_channel` equals the campaign's channel.

**Frontend.** One page, no router, no state library. `useDashboard(params)` fetches with AbortController (latest request wins). `useClock` holds `asOf`, `playing`, `speed`. Components: ClockBar (play/pause, speed, scrubber, date and time picker), FilterBar (range presets, channel, campaign, outcome), KpiStrip, ChannelOutcomes (stacked bar plus table: counts/% toggle, sort, expandable campaign rows with efficiency columns), VolumeChart, ActivityFeed, MaturityNote. Charts follow the dataviz skill.

**Dev run.** Two processes: `JAVA_HOME=<jdk21> ./mvnw spring-boot:run` in `backend/` (port 8080) and `npm run dev` in `frontend/` (port 5173, proxies `/api`).

**Conventions (moved here from CLAUDE.md).**
- Current state is the latest version per call with `updated_at <= asOf` (ties by `row_seq`); history is never dropped (BR-1). An empty outcome is "pending", never imputed, and counts in every denominator (BR-2).
- Money is `BigDecimal`. Time is `java.time` with IANA zones, never fixed offsets. Instants are bound as `Instant`/`OffsetDateTime`.
- `null` means n/a: zero spend or zero bookings gives n/a, never 0 or infinity. Label spend "budget-based estimate", revenue "booked revenue", chart time axes "local time".
- Every panel goes through the one shared filter path; no panel computes its own filter.
- `metrics` stays pure (no Spring, no DB). Plain `JdbcTemplate`, no JPA. Frontend: no state library, no router. Load the dataviz skill before building charts.

## 3. API (two endpoints, GET, JSON)
**`GET /api/meta`**: `{ clock:{min,max,default}, dataStart, dataEnd, channels[], campaigns[{id,name,channel,dailyBudgetUsd}], locations[{id,name,timezone}], outcomes[] }`. `clock.min/max` = min/max `updated_at`; `dataStart/dataEnd` = min/max `started_at`.

**`GET /api/dashboard`** params: `asOf` (default `clock.max`); `from` (inclusive) and `to` (exclusive), both `started_at` instants, **absent = unbounded (all time)**; repeatable `channel`, `campaign` (id or `unattributed`), `outcome` (booked, qualified_lead, not_qualified, missed, voicemail, pending); `granularity` = `hour|day` (default `hour`); `feedLimit` (default 50, max 200).
```
{ asOf, range:{from,to}, maturing,
  kpis:{calls, bookedCount, answerRate, bookedRate, qualifiedOrBetterRate, bookedRevenue},
  channels:[{channel, calls, outcomes:{booked,qualified_lead,not_qualified,missed,voicemail,pending},
             bookedRate, qualifiedOrBetterRate, bookedRevenue, spend, costPerBooking, roas,
             campaigns:[{campaignId|null, name, ...same fields}]}],
  timeseries:{granularity, buckets:[{start /*local wall-clock*/, calls, partial}]},
  feed:[{type, eventTime, callId, startedAt, durationSeconds, locationId, officeName, timezone,
         channel, campaignId|null, campaignName|null, outcome /*"pending" if unknown*/, revenueUsd|null}] }
```
`null` = n/a (rates with 0 calls; cost per booking and ROAS with 0 spend or 0 bookings). Event times are UTC instants; the client formats them in the office `timezone`. Only bucket keys are local on the server.
Errors: `400 {error}` for unparseable instants, unknown enum values, `from > to`. Any parseable `asOf` is accepted, including before the first version (0 calls) or after the last.

**UI default range.** The UI defaults to the **Last 7 days** preset, with **All time** alongside. A preset is rolling: it recomputes as the clock moves. Anchor `a = min(asOf, dataEnd)`; "Last 7 days" sends `from = a - 7d`, `to = a + 1s`; "All time" sends no `from` and `to = a + 1s`. Because the UI always sends `to`, a finished dataset never shows a false "maturing" note. The volume chart starts hourly for ranges of 14 days or less and daily otherwise; a manual Hourly/Daily choice holds until the range changes.

## 4. Rules fixed in the plan
- **Feed.** Events: `call_received` = `is_first_version` rows, `outcome_resolved` = `is_resolution_version` rows, each with `updated_at <= asOf`. Each row displays the call's current state; the date, channel/campaign and outcome filters test that current state. Order `eventTime desc, callId desc`, then `LIMIT`. Consequence (amends AC-07.5): with an outcome filter on, a call that starts to match brings its older "Call received" row in below newer rows. The "Outcome resolved" row still lands on top. Events with the same time order by call id descending, then event type descending (a resolution before a received). A consequence of testing the current state: with `outcome=pending`, a call's rows disappear once it resolves.
- **Clock.** Client timer, one request per tick, the next tick scheduled after the previous response. Speed 1h / 6h / 24h of data per second (default 6h, full replay about 4 minutes). Scrubber step 1h and its end snaps to `clock.max`. A date and time picker (UTC, to the minute) sets the clock and rejects values outside `[clock.min, clock.max]` with a message, leaving the clock where it was (AC-08.4). The clock label is shown in plain UTC words with the weekday.
- **Spend.** Window = `[from ?? dataStart, min(to ?? asOf, asOf)]`, days = seconds/86400, clamped at 0 (so `asOf < from` gives n/a). The date range sets the window; channel/campaign filters select which campaigns count; the outcome filter changes bookings only. Campaigns with no calls still count their budget. Unattributed calls add to neither spend nor bookings.
- **Maturity.** `maturing` = `asOf - min(to ?? asOf, asOf) <= 3 days`, boundary inclusive, computed server-side (AC-11).
- **Drill-down.** Each channel lists every catalog campaign of that channel (a campaign with no calls stays as a muted row labelled "No calls", with n/a rates, so a campaign that spends but gets no calls is visible), plus an "Unattributed" row only when unattributed calls exist. Campaign rows add up to the channel; channel and campaign rows carry the same fields. The UI sorts by calls, booked rate or qualified-or-better rate (n/a last, Unattributed pinned last).
- **Local buckets (BR-7).** Each call is bucketed by its office's `java.time` zone. Bucket keys are local wall-clock hour or day. Keys are zero-filled between the smallest and largest key of the matching calls and of the range edges, so the bucket sum always equals the filtered call total (AC-06.3). The range edges are read in office local time (start in the westernmost zone, end, exclusive, in the easternmost), so a range ending just after the last call never adds a local day that has not happened in any office.
- **Partial buckets.** A bucket is `partial` if, in ANY office zone, its local interval starts before `dataStart` or `from`, or ends after `asOf` or `to`. A `to` at or past the last call start (`dataEnd`) is not a cut, so the All time preset does not hatch the final day. At FINAL this flags 2026-08-31 (5 calls) and not 2026-10-29.

## 5. Test strategy
Layers: **U** pure-Java unit tests (metrics, bucketing, validator, hand-built fixtures); **A** Spring Boot + MockMvc tests on the real CSVs asserting literal expected numbers (the AC numbers, plus filter combinations and local-time buckets computed independently); **V** Vitest for frontend logic (formatters, query building, clock reducer, sort, % toggle, labels); **M** manual UI checklist with a screenshot per milestone. There is no browser automation, and the README says so.

**Independent cross-checks (computed separately from app code).**
- `scripts/profile_data.py` computes every AC number from the raw CSVs with pandas. It already asserts them (27 checks pass today). Every milestone gate runs `python3 scripts/profile_data.py data` and requires "All AC checks passed".
- The same script also computes filter combinations (including an empty result) and hourly and daily **local-time buckets** from the raw CSVs, and asserts them. The identical numbers are written into the Java `A` tests (`FilterCombinationsTest`, `LocalTimeBucketsTest`), so re-running the script re-derives them.
- AC-01.6 (no call counted twice) is an `A` test over every 6-hour instant that compares the API total with a plain `COUNT(DISTINCT call_id)` in the database.
- The literal AC numbers are also hard-coded in `A` tests, with the AC id in the test name.
- Partial buckets, maturity and spend edge cases use `U` fixtures.
- **Hand-verified anchors from raw rows**: `c_000021` has two rows in `data/calls.csv`: pending with `updated_at` 2026-10-07T22:23:33Z, then `booked`, 179.00, `updated_at` 2026-10-10T18:55:34Z. This supports AC-01.3 and AC-07.2 independently of the script.
- **Residual risk (stated):** the script and the app share the author's reading of the business rules. The independent numbers catch implementation bugs, not a wrong rule. The rules were approved with the spec.

**Per milestone loop:** write tests first from SPEC numbers and see them fail, implement the smallest change, then run `./mvnw test`, `npm test`, `npx tsc --noEmit`, `npm run build` and the Python script. Then run the app, screenshot it, and update the checklist. The human reads the diff.

## 6. Milestones
| M | Scope | REQ / ACs | Exit |
|---|---|---|---|
| M1 | **Thin slice.** Fix toolchain (JDK 21, Node 22, `mvnw`). Maven and Vite skeletons. CSV load into H2 with event flags. Current state at FINAL. `/api/meta`. `/api/dashboard` with `kpis` and `channels` (outcome counts only). React page: KPI strip plus outcomes-by-channel table. Vite proxy. | AC-01.1, 01.2, 02.1, 02.2, 04.1 | Page shows 5,000 / $432,894 / AC channel counts. A tests green. Screenshot. |
| M2 | **Clock and trust.** `asOf` param, ClockBar (play/pause/speed/scrubber/date and time picker), DataValidator with corruption tests, and the 6-hour no-double-count check. | AC-01.3 to 01.6, 04.2 (clock), 08.*, 12.* | 3,069 to 3,374 live; validator logs 0 violations; 6-hour check green. |
| M3 | **Calls that matter and drill-down.** Qualified-or-better rate and booked rate per channel, counts/% toggle, sort. Campaign rows plus Unattributed. | AC-02.3, 03.*, 09.* | AC rates match; drill-down sums to channel. |
| M4 | **Filters and volume.** FilterBar with presets, shared filter path, empty state, local buckets, hour/day switch, partial marking. | AC-04.2 (filters), 05.*, 06.* | Every panel obeys one filter state; bucket sum equals total; filter and bucket numbers match the independent computation. |
| M5 | **Activity feed.** | AC-07.* | New rows appear on top while playing; the 311 resolved events match the independent count. |
| M6 | **Efficiency and maturity.** Spend, cost per booking, ROAS, n/a handling, "recent days still maturing" note. | AC-10.*, 11.* | W60 figures match the independent computation. |
| M7 | **Delivery.** README (prerequisites, run steps, architecture diagram, decision summary, AI spend and how measured, testing honesty). History and secrets scan. Fresh-clone dry run in `/tmp`. | AC-13.* | Fresh clone shows the dashboard. |
Cut order if time runs out (SPEC ranking, last first): maturity (REQ-11), efficiency (REQ-10), drill-down (REQ-09), feed (REQ-07), volume (REQ-06).

## 7. REQ to milestone to test map
Test names are for the `A`, `U`, `V` layers; `M` = manual checklist item.

| AC | M | Tests |
|---|---|---|
| 01.1 | M1 | A `ac_01_1_finalTotalsAndOutcomes`; script |
| 01.2 | M1 | A `ac_01_2_finalRevenue`; script |
| 01.3 | M2 | A `ac_01_3_c000021PendingThenBooked` (3,069 / 3,374); script |
| 01.4 | M2 | A `ac_01_4_sep15Totals` (1,175; 17 pending); script |
| 01.5 | M2 | A `ac_01_5_beforeFirstVersionIsEmpty` (HTTP 200, 0 calls) |
| 01.6 | M2 | A `ac_01_6_noDoubleCountOnTheSixHourGrid`; U `sameTimestampTieUsesRowSeq` |
| 02.1 | M1 | A `ac_02_1_sixStatesSumToTotal`; M |
| 02.2 | M1 | A `ac_02_2_channelCallsAndBooked` |
| 02.3 | M3 | V `percentOfChannelCallsIncludesPending`; M toggle |
| 03.1 | M3 | A `ac_03_1_ratesPresentForChannelAndCampaign`; M |
| 03.2 | M3 | A `ac_03_2_channelQualifiedRates` (counts and 1 dp %) |
| 03.3 | M3 | A `ac_03_3_overallQualifiedRate` (2,284 / 5,000) |
| 03.4 | M3 | V `sortByQualifiedOrBooked`; M |
| 03.5 | M3 | U `pendingInDenominatorNeverNumerator` |
| 04.1 | M1 | A `ac_04_1_kpiStrip` at all time (78.9 / 24.1 / 45.7 / 5,000 / $432,894); V label "booked revenue" |
| 04.2 | M2, M4 | A kpis change with `asOf` and with each filter; M |
| 05.1 | M4 | A `filtersCombineWithAnd`; M each control incl. Unattributed and pending |
| 05.2 | M4 | A `onePathDrivesAllPanels`: for one explicit range, `kpis.calls` = sum of channel calls = sum of bucket counts; a feed row's call matches the filters is `ac_07_4_feedObeysFilters` |
| 05.3 | M4 | A `ac_05_3_oct1to8` (550 / 129 / 241) |
| 05.4 | M4 | A `ac_05_4_channelOutcomeCombo` (2,344 / 1,204 / 556) |
| 05.5 | M4 | A `emptyResultHasZeroCallsAndNullRates`; M empty state |
| 06.1 | M4 | V `presetLast7DaysAnchorsToMinAsOfDataEnd`; M hour/day switch |
| 06.2 | M4 | U `denverVsPhoenixSameInstantDifferentHour`, `dstEndRollover`; A `LocalTimeBucketsTest` |
| 06.3 | M4 | A `bucketSumEqualsFilteredTotal` for 7-day, all-time and W60 ranges |
| 06.4 | M4 | U `partialBucketRule` (2026-08-31 partial, 2026-10-29 not at FINAL; mid-replay current day partial), `aBucketCutByTheStartOfTheRangeIsPartial`, `aRangeEndingJustPastTheLastCallDoesNotCutTheFinalDay`; M "local time" label |
| 07.1 | M5 | A fields and order; V `formatsEventTimeInOfficeZone`; M columns |
| 07.2 | M5 | A `ac_07_2_c000021ResolvesAt185534` (absent at 18:55:00, present at 18:56:00); M live append |
| 07.3 | M5 | A `ac_07_3_311ResolvedEvents`; script |
| 07.4 | M5 | A `feedObeysFilters` |
| 07.5 | M5 | A `newEventsNeverBelowOldOnes` over the 6h grid (no filter, and channel filter); A `outcomeFilterMayInsertOlderCallReceived` documents the amended exception |
| 08.1 | M2 | V clock reducer; M play, pause, scrub |
| 08.2 | M2 | A (3,069 to 3,374); M no reload |
| 08.3 | M2 | V `pauseFreezesTicks`, `resumeContinues`; M |
| 08.4 | M2 | V `pickerOutsideRangeIsRejectedWithMessage`; M |
| 09.1 | M3 | A `campaignsSumToChannel` |
| 09.2 | M3 | A `ac_09_2_unattributed` (144 / 42 / 73 / $15,138) |
| 09.3 | M3, M6 | A in channel totals; U `unattributedExcludedFromEfficiency` |
| 10.1 | M6 | V `efficiencyLabelsSayBudgetBasedEstimate`; M |
| 10.2 | M6 | A `ac_10_2_campaignEfficiencyW60` (34.78 / 9.86; 257.14 / 1.37) |
| 10.3 | M6 | A `ac_10_3_channelEfficiencyW60` |
| 10.4 | M6 | A `zeroBudgetCampaignsAndOrganicDirectChannelsAreNull`; V renders "n/a" |
| 10.5 | M6 | U `spendScalesWithWindow` (30 d = half of 60 d); U `asOfBeforeFromGivesNa` |
| 10.6 | M6 | U `unattributedAddsNeitherSpendNorBookings` |
| 11.1, 11.2 | M6 | U `maturingBoundary` (exactly 3 d maturing; 3 d + 1 s absent); V note shown/hidden |
| 12.1 | M2 | U one corruption test per check, with the fixed-fields and regression definitions from section 2 |
| 12.2 | M2 | A validator returns 0 violations on real data; A captured log contains one count line per check |
| 12.3 | M2 | U each corruption test expects >= 1 violation |
| 12.4 | M2 | A checksum of `data/*.csv` before and after startup |
| 13.1 | M7 | M fresh clone in `/tmp`, follow the README |
| 13.2 | M7 | M scan history and tree for the brief and secret patterns; `.gitignore` review |
| 13.3 | M7 | M README sections present |

REQ coverage: REQ-01 M1/M2; 02 M1/M3; 03 M3; 04 M1/M2/M4; 05 M4; 06 M4; 07 M5; 08 M2; 09 M3; 10 M6; 11 M6; 12 M2; 13 M7.

## 8. Risks
- H2 `TIMESTAMP WITH TIME ZONE` parsing and ordering: covered by AC-01.x tests in M1/M2.
- JDK 26 as the Maven default: fixed by `JAVA_HOME` and the wrapper's README note.
- Clock tick load (5k rows per request): expected a few ms; measure in M2.
- Recharts defaults read poorly: apply the dataviz skill.
- `maturing` follows AC-11 literally for an explicit `to` past `dataEnd`; the UI avoids this by always sending `to = min(asOf, dataEnd) + 1s`.

## 9. Not doing
Auth, Docker, CI service, JPA/ORM, Redux, browser E2E automation, quarantine table, SSE/WebSocket push, caching, pagination beyond `feedLimit`, the Maven enforcer plugin and strict Node engine checks.
