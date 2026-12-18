"""Discovery: profile the raw CSVs to surface data-quality issues before writing the spec.

Usage: python3 scripts/profile_data.py [data_dir]
"""
import sys
from pathlib import Path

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
