"""Discovery: profile the raw CSVs to surface data-quality issues before writing the spec.

Usage: python3 scripts/profile_data.py [data_dir]
"""
import sys
from pathlib import Path

import numpy as np
import pandas as pd

data = Path(sys.argv[1] if len(sys.argv) > 1 else "data")
calls = pd.read_csv(data / "calls.csv", dtype=str, keep_default_na=False)
campaigns = pd.read_csv(data / "campaigns.csv", dtype=str, keep_default_na=False)
locations = pd.read_csv(data / "locations.csv", dtype=str, keep_default_na=False)


def section(title):
    print(f"\n=== {title} ===")


section("Shape")
print("rows:", len(calls), "unique call_id:", calls.call_id.nunique())

section("Empty values per column")
print((calls == "").sum().to_string())

section("Distinct values (categorical columns)")
for col in ["marketing_channel", "answered", "outcome", "campaign_id", "location_id", "tracking_number"]:
    print(col, dict(calls[col].value_counts(dropna=False)))

section("Duplicate call_ids")
dup = calls[calls.call_id.duplicated(keep=False)].sort_values(["call_id", "updated_at"])
print("call_ids with >1 row:", dup.call_id.nunique(), "| extra rows:", len(calls) - calls.call_id.nunique())
print("rows-per-id distribution:", dict(calls.call_id.value_counts().value_counts()))
exact = calls.duplicated(keep=False)
print("exact-duplicate rows:", int(exact.sum()))
print("sample:\n", dup.head(12).to_string())
# Which columns change between versions of the same call?
changed = {}
for _, g in dup.groupby("call_id"):
    for c in calls.columns:
        if g[c].nunique() > 1:
            changed[c] = changed.get(c, 0) + 1
print("columns differing across versions (count of call_ids):", changed)

section("Timestamp parsing")
for col in ["started_at", "ended_at", "updated_at"]:
    parsed = pd.to_datetime(calls[col], utc=True, errors="coerce")
    bad = calls[col][parsed.isna() & (calls[col] != "")]
    print(f"{col}: unparseable={len(bad)} sample={list(bad.unique()[:8])}")
    print(f"   non-Z formats sample: {list(calls[col][~calls[col].str.endswith('Z')].unique()[:8])}")
    calls[col + "_ts"] = parsed
assert calls.started_at_ts.notna().all(), "timestamp parsing failed"
print("started_at range:", calls.started_at_ts.min(), "->", calls.started_at_ts.max())
print("updated_at max:", calls.updated_at_ts.max())

section("Temporal consistency")
print("ended < started:", int((calls.ended_at_ts < calls.started_at_ts).sum()))
print("updated < ended:", int((calls.updated_at_ts < calls.ended_at_ts).sum()))
dur = pd.to_numeric(calls.duration_seconds, errors="coerce")
calc = (calls.ended_at_ts - calls.started_at_ts).dt.total_seconds()
print("duration non-numeric:", int(dur.isna().sum() - (calls.duration_seconds == "").sum()))
print("duration negative:", int((dur < 0).sum()), "| zero:", int((dur == 0).sum()))
print("duration != ended-started (>1s):", int(((dur - calc).abs() > 1).sum()))
print("duration stats:\n", dur.describe().to_string())
print("future-dated started_at (> max updated_at):", int((calls.started_at_ts > calls.updated_at_ts.max()).sum()))

section("Cross-field consistency")
print("answered x outcome:\n", pd.crosstab(calls.answered, calls.outcome.replace("", "<empty>")).to_string())
rev = pd.to_numeric(calls.revenue_usd, errors="coerce")
print("revenue non-numeric:", int(rev.isna().sum() - (calls.revenue_usd == "").sum()),
      "sample:", list(calls.revenue_usd[rev.isna() & (calls.revenue_usd != "")].unique()[:8]))
print("revenue negative:", int((rev < 0).sum()), "| zero:", int((rev == 0).sum()))
print("revenue by outcome (non-empty count / sum):\n",
      calls.assign(rev=rev).groupby(calls.outcome.replace("", "<empty>")).rev.agg(["count", "sum", "min", "max"]).to_string())
print("unanswered with agent_id:", int(((calls.answered == "false") & (calls.agent_id != "")).sum()))
print("answered without agent_id:", int(((calls.answered == "true") & (calls.agent_id == "")).sum()))

section("Referential integrity")
print("campaign_id not in campaigns:", dict(calls.campaign_id[~calls.campaign_id.isin(campaigns.campaign_id) & (calls.campaign_id != "")].value_counts()))
print("location_id not in locations:", dict(calls.location_id[~calls.location_id.isin(locations.location_id)].value_counts()))
m = calls.merge(campaigns[["campaign_id", "channel"]], on="campaign_id", how="left")
mismatch = m[(m.campaign_id != "") & (m.channel != m.marketing_channel)]
print("marketing_channel != campaign.channel:", len(mismatch))
print(mismatch.groupby(["campaign_id", "channel", "marketing_channel"]).size().head(20).to_string() if len(mismatch) else "")
print("no-campaign calls by channel:", dict(calls[calls.campaign_id == ""].marketing_channel.value_counts()))
print("tracking_number -> campaigns:", calls[calls.campaign_id != ""].groupby("tracking_number").campaign_id.nunique().to_dict())

section("Callers")
print("unique callers:", calls.caller_number_hash.nunique(), "| repeat callers (>1 call):",
      int((calls.drop_duplicates("call_id").caller_number_hash.value_counts() > 1).sum()))

section("Volume by day (UTC, deduped by latest updated_at)")
latest = calls.sort_values("updated_at_ts").drop_duplicates("call_id", keep="last")
print("deduped rows:", len(latest))
print(latest.set_index("started_at_ts").resample("D").size().to_string())


# =============================================================================
# Reference analysis behind SPEC.md (findings F1-F12 and acceptance criteria)
#
# Everything below is computed from the raw CSVs only, independently of the app
# code, so tests can be cross-checked against it. The AC CHECKS section at the
# end compares each number quoted in SPEC.md with a fresh computation and exits
# non-zero if any differ.
# =============================================================================
calls["row_seq"] = range(len(calls))  # file position, used as the BR-1 tie-break
calls["rev"] = pd.to_numeric(calls.revenue_usd, errors="coerce")
FINAL = calls.updated_at_ts.max()
MATTERS = ["booked", "qualified_lead"]  # BR-3


def current_state(asof):
    """BR-1: latest version per call_id with updated_at <= asof (ties: later file row)."""
    x = calls[calls.updated_at_ts <= asof].sort_values(["updated_at_ts", "row_seq"])
    return x.drop_duplicates("call_id", keep="last")


def rates(df):
    n = len(df)
    return dict(calls=n, booked=int((df.outcome == "booked").sum()),
                matters=int(df.outcome.isin(MATTERS).sum()), rev=float(df.rev.sum()))


def rates_by(df, key):
    """rates() for every value of `key`, as a DataFrame (pandas-version agnostic)."""
    return pd.DataFrame({k: rates(g) for k, g in df.groupby(key)}).T.astype(float)


versions = calls.sort_values(["updated_at_ts", "row_seq"])
final = current_state(FINAL)

section("F1/F3/F5 Version history")
multi = {k: g for k, g in versions.groupby("call_id") if len(g) > 1}
trans = {}
for g in multi.values():
    key = " -> ".join(g.outcome.replace("", "<empty>"))
    trans[key] = trans.get(key, 0) + 1
print("outcome transitions across versions:")
for k, v in sorted(trans.items(), key=lambda kv: -kv[1]):
    print(f"  {v:4d}  {k}")
fixed = ["started_at", "ended_at", "duration_seconds", "caller_number_hash", "tracking_number",
         "campaign_id", "marketing_channel", "location_id", "answered", "agent_id"]
print("fixed columns that ever differ across versions:",
      {c: sum(g[c].nunique() > 1 for g in multi.values()) for c in fixed if any(g[c].nunique() > 1 for g in multi.values())} or "none")
rev_changes = sum(g.revenue_usd[g.revenue_usd != ""].nunique() > 1 for g in multi.values())
rev_empty_to_val = sum((g.revenue_usd.iloc[0] == "") and (g.revenue_usd.iloc[-1] != "") for g in multi.values())
print("calls whose non-empty revenue changed amount:", rev_changes, "| revenue empty->value:", rev_empty_to_val)
reverts = sum(((g.outcome != "").cummax() & (g.outcome == "")).any() for g in multi.values())
print("calls where a resolved outcome reverts to empty:", reverts)
last_by_file = calls.drop_duplicates("call_id", keep="last").set_index("call_id").row_seq
last_by_upd = final.set_index("call_id").row_seq
print("calls whose last file row is not the latest updated_at:", int((last_by_file != last_by_upd.reindex(last_by_file.index)).sum()))
resolve_lag_h = pd.Series([(g.updated_at_ts.iloc[-1] - g.started_at_ts.iloc[0]).total_seconds() / 3600
                           for g in multi.values()])
print("hours from started_at to last update (multi-version calls):", resolve_lag_h.describe().round(1).to_dict())
res_lag = []
for g in multi.values():
    if g.outcome.iloc[0] == "" and (g.outcome != "").any():
        first_resolved = g[g.outcome != ""].iloc[0]
        res_lag.append((first_resolved.updated_at_ts - g.started_at_ts.iloc[0]).total_seconds() / 3600)
print("hours from started_at to first resolved outcome:", pd.Series(res_lag).describe().round(1).to_dict())
pending_final = final[final.outcome == ""]
print("pending at FINAL:", len(pending_final), "| age in days at FINAL:",
      ((FINAL - pending_final.started_at_ts).dt.days.describe().round(1)).to_dict())

section("BR-10 Activity feed events")
first = versions.drop_duplicates("call_id", keep="first")
print("first-record lag after ended_at (s):",
      (first.updated_at_ts - first.ended_at_ts).dt.total_seconds().describe(percentiles=[.5, .99]).round(0).to_dict())
print("first-record lag after started_at (s):",
      (first.updated_at_ts - first.started_at_ts).dt.total_seconds().describe(percentiles=[.5, .9, .99]).round(0).to_dict())
resolved = []
for cid, g in versions.groupby("call_id"):
    if g.outcome.iloc[0] == "" and (g.outcome != "").any():
        r = g[g.outcome != ""].iloc[0]
        resolved.append((cid, r.updated_at_ts, r.outcome, r.revenue_usd))
resolved = pd.DataFrame(resolved, columns=["call_id", "t", "outcome", "revenue_usd"])
print("outcome-resolved events:", len(resolved), "| call-received events:", len(first))
events = pd.concat([
    pd.DataFrame({"t": first.updated_at_ts, "type": "call_received", "call_id": first.call_id}),
    pd.DataFrame({"t": resolved.t, "type": "outcome_resolved", "call_id": resolved.call_id}),
]).sort_values("t").reset_index(drop=True)
spans = []
for asof in pd.date_range("2026-09-02", "2026-10-29", freq="37min", tz="UTC"):
    vis = events[events.t <= asof].tail(50)
    spans.append((asof, (vis.t.max() - vis.t.min()).total_seconds() / 3600))
sp = pd.DataFrame(spans, columns=["asof_ts", "span_h"])
print("hours covered by the newest 50 events, sampled asOf: ", sp.span_h.describe().round(1).to_dict())
print("median span by UTC hour of asOf:", sp.groupby(sp.asof_ts.dt.hour).span_h.median().round(1).to_dict())

section("F7/F12 Final-state breakdowns (AC-02, AC-03, AC-09)")
final = final.merge(campaigns.assign(daily_budget_usd=campaigns.daily_budget_usd.astype(float)),
                    on="campaign_id", how="left", suffixes=("", "_cmp"))
by_ch = rates_by(final, "marketing_channel")
by_ch["booked_rate"] = (by_ch.booked / by_ch.calls).round(4)
by_ch["matters_rate"] = (by_ch.matters / by_ch.calls).round(4)
print(by_ch.sort_values("matters_rate", ascending=False).to_string())
unattr = final[final.campaign_id == ""]
print("unattributed:", rates(unattr))
print("overall:", rates(final), "| answer rate:", round((final.answered == "true").mean(), 4))
pend_by_ch = final[final.outcome == ""].marketing_channel.value_counts().to_dict()
print("pending by channel:", pend_by_ch)

section("BR-8 Efficiency, 60-day window (AC-10)")
DAYS = 60
attrib = final[final.campaign_id != ""]
camp = rates_by(attrib, "campaign_id")
camp = camp.join(campaigns.set_index("campaign_id").assign(budget=lambda x: x.daily_budget_usd.astype(float))[["name", "channel", "budget"]])
camp["spend"] = camp.budget * DAYS
camp["cost_per_booking"] = np.where((camp.spend > 0) & (camp.booked > 0), camp.spend / camp.booked, np.nan).round(2)
camp["roas"] = np.where(camp.spend > 0, camp.rev / camp.spend, np.nan).round(2)
print(camp[["name", "calls", "booked", "matters", "rev", "spend", "cost_per_booking", "roas"]].to_string())
chan = camp.groupby("channel").agg(booked=("booked", "sum"), rev=("rev", "sum"), spend=("spend", "sum"))
chan["cost_per_booking"] = np.where((chan.spend > 0) & (chan.booked > 0), chan.spend / chan.booked, np.nan).round(2)
chan["roas"] = np.where(chan.spend > 0, chan.rev / chan.spend, np.nan).round(2)
print(chan.to_string())

section("F9 Local-time shape")
loc_tz = locations.set_index("location_id").timezone
local = [t.tz_convert(loc_tz[l]) for t, l in zip(final.started_at_ts, final.location_id)]
final["local_hour"] = [t.hour for t in local]
print("calls by office-local hour:", final.local_hour.value_counts().sort_index().to_dict())
print("UTC hours:", sorted(final.started_at_ts.dt.hour.unique()))
print("local hour range:", final.local_hour.min(), "to", final.local_hour.max(),
      "(i.e. calls from", f"{final.local_hour.min():02d}:00 to {final.local_hour.max() + 1:02d}:00)")
print("last day (2026-10-30) calls started:", int((final.started_at_ts.dt.date.astype(str) == "2026-10-30").sum()))

section("F11 Caller hash behaviour")
cc = final.caller_number_hash.value_counts()
print("callers:", len(cc), "| repeat callers:", int((cc > 1).sum()), "| max calls by one caller:", int(cc.max()))
print("callers on >1 channel:", int((final.groupby("caller_number_hash").marketing_channel.nunique() > 1).sum()),
      "| on >1 office:", int((final.groupby("caller_number_hash").location_id.nunique() > 1).sum()))
seq = final.sort_values("started_at_ts").copy()
seq["nth"] = seq.groupby("caller_number_hash").cumcount().clip(upper=3)
print("booked rate by caller's nth call:", (seq.assign(b=seq.outcome == "booked").groupby("nth").b.mean().round(3)).to_dict())
by_time = final.sort_values("started_at_ts").copy()
by_time["next_call"] = by_time.groupby("caller_number_hash").started_at_ts.shift(-1)
unanswered = by_time[by_time.outcome.isin(["missed", "voicemail"])]
print("missed/voicemail calls (deduped):", len(unanswered),
      "| with a later call from the same caller within 24h:",
      int(((unanswered.next_call - unanswered.started_at_ts) < pd.Timedelta(days=1)).sum()))

section("AC CHECKS (numbers quoted in SPEC.md)")
failures = []


def check(name, actual, expected):
    ok = actual == expected
    if not ok:
        failures.append(name)
    print(("PASS " if ok else "FAIL ") + name + ("" if ok else f"  actual={actual!r} expected={expected!r}"))


oc = final.outcome.replace("", "pending").value_counts().to_dict()
check("AC-01.1 total calls", len(final), 5000)
check("AC-01.1 outcome counts", oc, {"not_qualified": 1620, "booked": 1204, "qualified_lead": 1080,
                                    "missed": 686, "voicemail": 369, "pending": 41})
check("AC-01.2 booked revenue", float(final.rev.sum()), 432894.0)
a1 = current_state(pd.Timestamp("2026-10-08T00:00:00Z"))
a2 = current_state(pd.Timestamp("2026-10-11T00:00:00Z"))
r1 = a1[a1.call_id == "c_000021"].iloc[0]
r2 = a2[a2.call_id == "c_000021"].iloc[0]
check("AC-01.3 calls at 2026-10-08", len(a1), 3069)
check("AC-01.3 c_000021 pending at 2026-10-08", (r1.outcome, r1.revenue_usd), ("", ""))
check("AC-01.3 calls at 2026-10-11", len(a2), 3374)
check("AC-01.3 c_000021 booked $179 at 2026-10-11", (r2.outcome, r2.revenue_usd), ("booked", "179.00"))
a3 = current_state(pd.Timestamp("2026-09-15T00:00:00Z"))
check("AC-01.4 calls / pending at 2026-09-15", (len(a3), int((a3.outcome == "").sum())), (1175, 17))
check("AC-01.5 calls before first record", len(current_state(calls.updated_at_ts.min() - pd.Timedelta(seconds=1))), 0)
bad = 0
for asof in pd.date_range(calls.updated_at_ts.min(), FINAL, freq="6h"):
    cs = current_state(asof)
    distinct = calls[calls.updated_at_ts <= asof].call_id.nunique()
    bad += (cs.call_id.duplicated().any() or len(cs) != distinct)
cs = current_state(FINAL)
bad += (cs.call_id.duplicated().any() or len(cs) != calls.call_id.nunique())
check("AC-01.6 no double count at 6h samples + FINAL", bad, 0)
exp_ch = {"paid_search": (2344, 556), "organic": (733, 201), "social": (613, 90),
          "direct": (532, 171), "referral": (454, 145), "display": (324, 41)}
check("AC-02.2 channel calls/booked",
      {k: (int(v.calls), int(v.booked)) for k, v in by_ch.iterrows()}, exp_ch)
exp_m = {"referral": (239, 454), "direct": (268, 532), "organic": (360, 733),
         "paid_search": (1069, 2344), "social": (242, 613), "display": (106, 324)}
check("AC-03.2 qualified-or-better counts/calls",
      {k: (int(v.matters), int(v.calls)) for k, v in by_ch.iterrows()}, exp_m)
check("AC-03.2 rates (1 dp %)",
      {k: round(100 * v.matters / v.calls, 1) for k, v in by_ch.iterrows()},
      {"referral": 52.6, "direct": 50.4, "organic": 49.1, "paid_search": 45.6, "social": 39.5, "display": 32.7})
check("AC-03.3 overall qualified-or-better", (int(final.outcome.isin(MATTERS).sum()), len(final)), (2284, 5000))
check("AC-04.1 answer/booked/matters %",
      (round(100 * (final.answered == "true").mean(), 1), round(100 * (final.outcome == "booked").mean(), 1),
       round(100 * final.outcome.isin(MATTERS).mean(), 1)), (78.9, 24.1, 45.7))
w = final[(final.started_at_ts >= "2026-10-01") & (final.started_at_ts < "2026-10-08")]
check("AC-05.3 Oct 1-8 calls/booked/matters", (len(w), int((w.outcome == "booked").sum()), int(w.outcome.isin(MATTERS).sum())), (550, 129, 241))
check("AC-05.4 paid_search / booked / both",
      (int((final.marketing_channel == "paid_search").sum()), int((final.outcome == "booked").sum()),
       int(((final.marketing_channel == "paid_search") & (final.outcome == "booked")).sum())), (2344, 1204, 556))
check("AC-06.4 calls started on 2026-10-30", int((final.started_at_ts.dt.date.astype(str) == "2026-10-30").sum()), 9)
u = rates(unattr)
check("AC-09.2 unattributed calls/booked/matters/revenue", (u["calls"], u["booked"], u["matters"], u["rev"]), (144, 42, 73, 15138.0))
check("AC-10.2 cmp_11 cost/booking, ROAS", (camp.loc["cmp_11", "cost_per_booking"], camp.loc["cmp_11", "roas"]), (34.78, 9.86))
check("AC-10.2 cmp_07 cost/booking, ROAS", (camp.loc["cmp_07", "cost_per_booking"], camp.loc["cmp_07", "roas"]), (257.14, 1.37))
check("AC-10.3 channel cost/booking, ROAS",
      {k: (chan.loc[k, "cost_per_booking"], chan.loc[k, "roas"]) for k in ["referral", "paid_search", "social", "display"]},
      {"referral": (39.13, 9.07), "paid_search": (106.91, 3.31), "social": (133.33, 2.72), "display": (234.15, 1.7)})
check("AC-10.4 $0-budget campaigns/channels n/a",
      (camp.loc[["cmp_08", "cmp_09"], "cost_per_booking"].isna().all(), chan.loc[["organic", "direct"], "cost_per_booking"].isna().all()), (True, True))
asof_a = pd.Timestamp("2026-10-10T18:56:00Z")
asof_b = pd.Timestamp("2026-10-10T18:55:00Z")
ev_a = resolved[resolved.t <= asof_a].sort_values("t").iloc[-1]
check("AC-07.2 newest resolved event at 18:56",
      (ev_a.call_id, ev_a.outcome, ev_a.revenue_usd, str(ev_a.t)), ("c_000021", "booked", "179.00", "2026-10-10 18:55:34+00:00"))
check("AC-07.2 c_000021 absent/pending at 18:55",
      ("c_000021" in set(resolved[resolved.t <= asof_b].call_id),
       current_state(asof_b).set_index("call_id").loc["c_000021", "outcome"]), (False, ""))
check("AC-07.3 outcome-resolved events", len(resolved), 311)
check("F2 raw vs deduped booked/revenue",
      (int((calls.outcome == "booked").sum()), float(calls.rev.sum()), len(calls)), (1222, 438616.0, 5411))

# =============================================================================
# FILTER AND LOCAL-TIME BUCKET CHECKS: the same numbers the Java FilterCombinationsTest and
# LocalTimeBucketsTest assert, re-derived here from the raw CSVs with pandas.
# =============================================================================
OUTCOME_KEYS = ["booked", "qualified_lead", "not_qualified", "missed", "voicemail", "pending"]


def filtered(df, params):
    """Apply the dashboard filters to a current-state frame: AND across filters, OR within one."""
    x = df
    if "from" in params:
        x = x[x.started_at_ts >= pd.Timestamp(params["from"])]
    if "to" in params:
        x = x[x.started_at_ts < pd.Timestamp(params["to"])]
    if "channel" in params:
        x = x[x.marketing_channel.isin(params["channel"])]
    if "campaign" in params:
        ids = [("" if c == "unattributed" else c) for c in params["campaign"]]
        x = x[x.campaign_id.isin(ids)]
    if "outcome" in params:
        vals = [("" if o == "pending" else o) for o in params["outcome"]]
        x = x[x.outcome.isin(vals)]
    return x


def local_buckets():
    """Calls per local wall-clock hour and day, bucketed in each call's OWN office time zone (pandas tz rules)."""
    zones = locations.set_index("location_id").timezone.to_dict()
    anchor = min(FINAL, final.started_at_ts.max())
    windows = {
        "last7": {"from": anchor - pd.Timedelta(days=7), "to": anchor + pd.Timedelta(seconds=1)},
        "w60": {"from": pd.Timestamp("2026-09-01T00:00:00Z"), "to": pd.Timestamp("2026-10-31T00:00:00Z")},
    }
    out = {}
    for name, w in windows.items():
        x = final[(final.started_at_ts >= w["from"]) & (final.started_at_ts < w["to"])]
        local = pd.concat([g.started_at_ts.dt.tz_convert(zones[loc]).dt.tz_localize(None) for loc, g in x.groupby("location_id")])
        hour = local.dt.floor("h").dt.strftime("%Y-%m-%dT%H:00:00").value_counts().sort_index()
        day = local.dt.strftime("%Y-%m-%d").value_counts().sort_index()
        out[name] = {"from": w["from"].strftime("%Y-%m-%dT%H:%M:%SZ"), "to": w["to"].strftime("%Y-%m-%dT%H:%M:%SZ"),
                     "hour": {k: int(v) for k, v in hour.items()}, "day": {k: int(v) for k, v in day.items()}}
    return out



FILTER_CASES = [
    ('channel paid_search', {'channel': ['paid_search']}, 2344, [556, 513, 757, 317, 175, 26], '197115.00'),
    ('channels paid_search + organic', {'channel': ['paid_search', 'organic']}, 3077, [757, 672, 950, 440, 228, 30], '274890.00'),
    ('campaign cmp_01', {'campaign': ['cmp_01']}, 634, [148, 131, 213, 86, 46, 10], '50816.00'),
    ('campaign unattributed', {'campaign': ['unattributed']}, 144, [42, 31, 41, 23, 7, 0], '15138.00'),
    ('campaign cmp_01 + unattributed', {'campaign': ['cmp_01', 'unattributed']}, 778, [190, 162, 254, 109, 53, 10], '65954.00'),
    ('outcome booked', {'outcome': ['booked']}, 1204, [1204, 0, 0, 0, 0, 0], '432894.00'),
    ('outcome pending', {'outcome': ['pending']}, 41, [0, 0, 0, 0, 0, 41], '0.00'),
    ('outcomes missed + voicemail', {'outcome': ['missed', 'voicemail']}, 1055, [0, 0, 0, 686, 369, 0], '0.00'),
    ('range Oct 1-8', {'from': '2026-10-01T00:00:00Z', 'to': '2026-10-08T00:00:00Z'}, 550, [129, 112, 191, 72, 45, 1], '50157.00'),
    ('channel paid_search + outcome booked', {'channel': ['paid_search'], 'outcome': ['booked']}, 556, [556, 0, 0, 0, 0, 0], '197115.00'),
    ('range + channel social + outcome qualified_lead', {'channel': ['social'], 'from': '2026-10-01T00:00:00Z', 'outcome': ['qualified_lead'], 'to': '2026-10-08T00:00:00Z'}, 17, [0, 17, 0, 0, 0, 0], '0.00'),
    ('campaign cmp_04 + outcome pending', {'campaign': ['cmp_04'], 'outcome': ['pending']}, 3, [0, 0, 0, 0, 0, 3], '0.00'),
    ('EMPTY channel paid_search + campaign cmp_08', {'campaign': ['cmp_08'], 'channel': ['paid_search']}, 0, [0, 0, 0, 0, 0, 0], '0.00'),
]
for name, params, calls_expected, outcomes_expected, revenue_expected in FILTER_CASES:
    x = filtered(final, params)
    oc_x = x.outcome.replace("", "pending").value_counts().to_dict()
    check("filter: " + name, (len(x), [int(oc_x.get(k, 0)) for k in OUTCOME_KEYS], f"{x.rev.sum():.2f}"),
          (calls_expected, outcomes_expected, revenue_expected))

buckets = local_buckets()
check("buckets: last 7 days by local day", buckets["last7"]["day"], {'2026-10-22': 1, '2026-10-23': 102, '2026-10-24': 68, '2026-10-25': 19, '2026-10-26': 80, '2026-10-27': 104, '2026-10-28': 96, '2026-10-29': 121})
check("buckets: 2026-10-27 by local hour", {k: v for k, v in buckets["last7"]["hour"].items() if k.startswith("2026-10-27")},
      {'2026-10-27T07:00:00': 1, '2026-10-27T08:00:00': 5, '2026-10-27T09:00:00': 8, '2026-10-27T10:00:00': 12, '2026-10-27T11:00:00': 12, '2026-10-27T12:00:00': 11, '2026-10-27T13:00:00': 14, '2026-10-27T14:00:00': 13, '2026-10-27T15:00:00': 6, '2026-10-27T16:00:00': 6, '2026-10-27T17:00:00': 7, '2026-10-27T18:00:00': 5, '2026-10-27T19:00:00': 4})
check("buckets: 60 days by local day", buckets["w60"]["day"], {'2026-08-31': 5, '2026-09-01': 96, '2026-09-02': 116, '2026-09-03': 93, '2026-09-04': 109, '2026-09-05': 65, '2026-09-06': 16, '2026-09-07': 91, '2026-09-08': 91, '2026-09-09': 104, '2026-09-10': 113, '2026-09-11': 108, '2026-09-12': 58, '2026-09-13': 21, '2026-09-14': 92, '2026-09-15': 92, '2026-09-16': 118, '2026-09-17': 102, '2026-09-18': 95, '2026-09-19': 52, '2026-09-20': 27, '2026-09-21': 90, '2026-09-22': 108, '2026-09-23': 83, '2026-09-24': 84, '2026-09-25': 112, '2026-09-26': 57, '2026-09-27': 29, '2026-09-28': 113, '2026-09-29': 103, '2026-09-30': 82, '2026-10-01': 96, '2026-10-02': 108, '2026-10-03': 68, '2026-10-04': 19, '2026-10-05': 82, '2026-10-06': 85, '2026-10-07': 98, '2026-10-08': 132, '2026-10-09': 115, '2026-10-10': 51, '2026-10-11': 34, '2026-10-12': 112, '2026-10-13': 112, '2026-10-14': 90, '2026-10-15': 89, '2026-10-16': 104, '2026-10-17': 61, '2026-10-18': 20, '2026-10-19': 97, '2026-10-20': 102, '2026-10-21': 104, '2026-10-22': 106, '2026-10-23': 102, '2026-10-24': 68, '2026-10-25': 19, '2026-10-26': 80, '2026-10-27': 104, '2026-10-28': 96, '2026-10-29': 121})

print(f"\n{len(failures)} failed" if failures else "\nAll AC checks passed")
if failures:
    sys.exit(1)
