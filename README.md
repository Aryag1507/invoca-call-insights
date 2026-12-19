# Call Insights Dashboard

A dashboard that shows a marketing manager which channels and campaigns produce valuable inbound calls. It covers 5,000 calls from three CSV files: outcomes by channel and campaign, call volume over time, a live activity feed, and estimated cost per booking.

- **Backend:** Java 21, Spring Boot, in-memory H2. Two read-only endpoints.
- **Frontend:** React, TypeScript, Vite, Recharts. One page.
- **Correctness:** every headline number is re-derived from the raw CSVs by an independent script.

## Contents

1. [Run it](#run-it)
2. [Design](#design)
3. [API contracts](#api-contracts)
4. [Architecture trade-offs](#architecture-trade-offs)
5. [Verification](#verification)
6. [Limitations and next steps](#limitations-and-next-steps)
7. [AI use](#ai-use)

## Run it

Requires JDK 21 (Maven wrapper included), Node 22 (`.nvmrc`; 20 or newer works) and, for the cross-check script only, Python 3 with `pandas` and `numpy`.

```bash
# Terminal 1: backend on :8080. Loads data/*.csv before accepting requests.
# If your default JDK is not 21 (macOS): export JAVA_HOME=$(/usr/libexec/java_home -v 21)
cd backend && ./mvnw spring-boot:run

# Terminal 2: frontend on :5173, proxies /api to the backend
cd frontend && npm install && npm run dev
```

Open <http://localhost:5173>. The page opens on **Last 7 days**. Select **All time** for the full 5,000 calls and $432,894 of booked revenue.

**The clock.** The data ends on 2026-10-30, so a live "now" would show nothing. The dashboard instead replays history on a clock that starts at the end of the data. Press play to advance it, change the speed, or scrub or type a time to go back. Every panel follows the clock without a reload. Paused, it is a static report.

## Design

### System

![Architecture](docs/architecture.png)

There are no external systems. The browser calls two endpoints. The backend runs SQL through `JdbcTemplate` against H2, which is filled from `data/` once at startup.

| Layer | Package or path | Responsibility |
|---|---|---|
| Load | `load/` | `CsvLoader` reads the CSVs into H2. `DataValidator` checks the data and logs violation counts. |
| Store | `store/` | SQL only: each call's current state at `asOf`, then the filters. Also reads the feed and the catalog. |
| Metrics | `metrics/` | Pure Java: counts, rates, spend, cost per booking, ROAS, local-time bucketing. No Spring, no database. |
| API | `api/` | Two controllers, parameter validation, one error handler. |
| UI | `frontend/src/` | One component per panel. `useDashboard` fetches. One clock and one filter state feed every panel. |
| Check | `scripts/profile_data.py` | Recomputes the acceptance numbers from the raw CSVs with pandas, with no app code. |

SQL selects and filters rows. Java does the arithmetic. One filter path feeds every panel, so panels cannot disagree.

### Flows

**Meta: once, when the page opens.** The page needs to know what is possible before it can ask for data: the clock's range and the filter options.

![Meta flow](docs/flow1_meta.png)

**Dashboard: on every clock tick or filter change.** The browser sends the clock as `asOf` plus the filters. The server keeps no session state. It selects each call's latest version at or before `asOf`, applies the filters, and computes every panel from that one list. A newer request cancels the older one, so the screen always shows the latest answer.

![Dashboard flow](docs/flow2_dashboard.png)

### Data model

Three tables: `call_versions`, `campaigns`, `locations`. `call_versions` keeps every version of every call. A call's outcome and revenue arrive 24 to 72 hours after it starts, as later rows with a newer `updated_at`.

## API contracts

Two `GET` endpoints, JSON. Responses below are real, from the running app, with arrays truncated.

### `GET /api/meta`

Called once on page load (see Flows). Returns the clock bounds, the filter options and the data the UI needs before its first dashboard request.

```json
{
  "clock": { "min": "2026-09-01T00:39:37Z", "max": "2026-11-01T13:33:15Z", "default": "2026-11-01T13:33:15Z" },
  "dataStart": "2026-09-01T00:39:12Z",
  "dataEnd": "2026-10-30T02:22:51Z",
  "channels": ["direct", "display", "organic", "paid_search", "referral", "social"],
  "campaigns": [{ "id": "cmp_01", "name": "Search - Brand Terms", "channel": "paid_search", "dailyBudgetUsd": 150.0 }],
  "locations": [{ "id": "loc_01", "name": "Northside Office", "timezone": "America/New_York" }],
  "outcomes": ["booked", "qualified_lead", "not_qualified", "missed", "voicemail", "pending"]
}
```

### `GET /api/dashboard`

Returns every panel for one clock instant and one filter set.

| Parameter | Meaning | Default |
|---|---|---|
| `asOf` | The clock: the instant the data is viewed at | `clock.max` |
| `from`, `to` | Call start range, `from` inclusive and `to` exclusive | Absent means all time |
| `channel`, `campaign`, `outcome` | Repeatable filters. `campaign` accepts `unattributed`. `outcome` accepts `pending`. | None |
| `granularity` | `hour` or `day` | `hour` |
| `feedLimit` | Feed length, at most 200 | 50 |

Example: `/api/dashboard?asOf=2026-11-01T13:33:15Z&from=2026-10-24T00:00:00Z&granularity=day&feedLimit=2`

```json
{
  "asOf": "2026-11-01T13:33:15Z",
  "range": { "from": "2026-10-24T00:00:00Z", "to": null },
  "kpis": {
    "calls": 497, "bookedCount": 114, "answerRate": 0.7706, "bookedRate": 0.2294,
    "qualifiedOrBetterRate": 0.4266, "bookedRevenue": 36870.0
  },
  "channels": [{
    "channel": "paid_search", "calls": 238,
    "outcomes": { "booked": 54, "qualified_lead": 44, "not_qualified": 79, "missed": 34, "voicemail": 23, "pending": 4 },
    "bookedRate": 0.2269, "qualifiedOrBetterRate": 0.4118, "bookedRevenue": 17368.0,
    "spend": 8393.46, "costPerBooking": 158.37, "roas": 1.968,
    "campaigns": [{ "campaignId": "cmp_02", "name": "Search - Core Services", "calls": 95, "...": "same fields as the channel" }]
  }],
  "timeseries": {
    "granularity": "day",
    "buckets": [{ "start": "2026-10-23", "calls": 9, "partial": true }, { "start": "2026-10-24", "calls": 68, "partial": false }]
  },
  "feed": [{
    "type": "outcome_resolved", "eventTime": "2026-11-01T13:33:15Z", "callId": "c_001940",
    "startedAt": "2026-10-29T22:43:36Z", "officeName": "Bayside Office", "timezone": "America/Los_Angeles",
    "channel": "social", "campaignId": "cmp_05", "outcome": "not_qualified", "revenueUsd": null
  }]
}
```

**Conventions**
- `null` means not applicable, such as a rate over zero calls or cost per booking with no bookings. The UI shows "n/a".
- Rates are unrounded fractions and the UI formats them. Money is exact decimal.
- Event times are UTC instants, which the client formats in each office's zone. Only bucket keys are local, and `partial` marks a bucket cut off by the range or the clock.
- Bad input returns `400` with a message. For example, `?outcome=bogus` returns `{"error":"unknown outcome: bogus (allowed: [booked, qualified_lead, ...])"}`.

## Architecture trade-offs

Each entry lists what was chosen, what it buys, what it costs and when to revisit. Code-level choices are in [DECISIONS.md](DECISIONS.md).

### 1. In-memory H2 instead of Postgres
- **Gain:** zero setup, typed timestamps and window functions, and isolated tests. The SQL stays portable.
- **Cost:** data reloads at every start, and it is one process with nothing persisted.
- **Revisit:** when data must persist or more than one user is involved. The SQL is written to be portable, so the move is a driver and schema change, not a rewrite.

### 2. One `/api/dashboard` response for every panel
- **Gain:** the KPIs, channel table, chart and feed always describe the same instant and the same filters. They cannot disagree, and the client has one request to manage.
- **Cost:** every tick recomputes the whole snapshot. Measured locally, the all-time response is about 107 KB and takes 80 to 185 ms.
- **Revisit:** when payloads grow. Split into per-panel endpoints, or aggregate in SQL.

### 3. Stateless server with a replayable clock on the client
- **Gain:** the clock is just a parameter (`asOf`), so any request is reproducible, there are no sessions, and tests drive time directly. The data ends in October 2026, so a live "now" would be empty. Replaying history lets late outcomes appear as the clock moves, and pausing gives a static report.
- **Cost:** the client polls, with one request per tick. It is a replay, so someone expecting streaming sees history.
- **Revisit:** with a live feed, use real time and server push (SSE or WebSocket).

### 4. Keep every call version and resolve the current one per request
- **Gain:** the clock needs history. Without it, "as of" could not be answered.
- **Cost:** each request runs a window function over all 5,411 rows.
- **Revisit:** at larger volume, materialize the current state.

### 5. Manual UI checks instead of browser automation
- **Why:** browser automation costs more than it adds for a single-page, read-only dashboard.
- **Gain:** the effort went where the risk is, the numbers. The backend tests assert literal figures on the real CSVs, and the independent script re-derives them. The UI logic that can be unit-tested is: formatting, query building, the clock and sorting.
- **Cost:** the wiring between panels and the API has no automated regression net. The UI was checked by hand in the running app.
- **Revisit:** after the MVP, add a browser smoke test: load, play, filter.

## Verification

```bash
cd backend  && ./mvnw test                  # unit and Spring Boot/MockMvc tests on the real CSVs
cd frontend && npm test                     # Vitest
cd frontend && npx tsc --noEmit && npm run build
python3 scripts/profile_data.py data        # must end with "All AC checks passed"
```

**Covered.** Rates, spend, bucketing and validator rules on hand-built fixtures, including deliberately corrupted data. The literal acceptance numbers on the real CSVs. That no call is counted twice at any six-hour step of the replay. That `data/` is never modified. Frontend formatting, query building, the clock and sorting.

**Not covered.**
- The script and the app share one reading of the rules, as noted above.
- Mutation checks, where a rule is broken on purpose to see a test fail, were run by subagents. The results were not saved, so they cannot be repeated from this repository.
- AI review agents with no memory of the build reviewed parts of the code. Their findings were checked, not taken as given. They do not replace a human review.

## Limitations and next steps

- It replays history and does not take a live feed.
- Cost per booking and ROAS are only as good as the full-budget assumption.
- Outcomes by channel are shown as a table, with no chart.
- Each request recomputes from up to 5,000 rows in memory. This is fine here and is the first thing to change at scale.
- Not built: auth, Docker, CI, push updates and browser end-to-end tests.
- Next: real spend data, an outcome chart, breakdowns by agent and office, and persistent storage.

## AI use

Built with Claude Code. The workflow below shows how the work was split between the models and the human.

![AI-assisted development workflow](docs/workflow.png)

**Total AI spend: 92.42 USD**
