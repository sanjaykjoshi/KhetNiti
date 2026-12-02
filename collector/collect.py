#!/usr/bin/env python3
"""
KhetNiti price collector (runs on GitHub Actions).

Pulls Haryana mandi prices from data.gov.in (Agmarknet open data), keeps the
history in data/raw/YYYY-MM.csv and writes data/app.json for the phone app.
Standard library only.
"""
import csv
import datetime as dt
import glob
import json
import os
import statistics
import sys
import time
import urllib.parse
import urllib.request

KEY = os.environ.get("DATA_GOV_KEY", "").strip()
STATE = "Haryana"
DAILY = "9ef84268-d588-465a-a308-a864a43d0070"      # current daily prices
HISTORY = "35985678-0d79-46b4-9ed6-6f13308a1d24"    # variety-wise daily prices (has dates)
BASE = "https://api.data.gov.in/resource/"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
# On the server, history lives outside the git checkout so updates never touch it.
DATA = os.environ.get("KHETNITI_DATA", os.path.join(ROOT, "data"))
RAW = os.path.join(DATA, "raw")
START = time.time()
BUDGET = int(os.environ.get("BUDGET_MIN", "22")) * 60  # seconds


def time_left():
    return BUDGET - (time.time() - START)


FIELDS = ["date", "district", "market", "commodity", "variety", "grade", "min", "max", "modal"]


def get(resource, params, tries=2):
    q = {"api-key": KEY, "format": "json"}
    q.update(params)
    url = BASE + resource + "?" + urllib.parse.urlencode(q)
    last = None
    for i in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "KhetNiti/1.0"})
            with urllib.request.urlopen(req, timeout=40) as r:
                return json.loads(r.read().decode("utf-8"))
        except Exception as e:  # noqa
            last = e
            time.sleep(3)
    raise RuntimeError(f"{resource}: {last}")


def pick(rec, *names):
    low = {k.lower(): v for k, v in rec.items()}
    for n in names:
        v = low.get(n.lower())
        if v not in (None, ""):
            return v
    return ""


def norm_date(s):
    s = str(s).strip()
    for f in ("%d/%m/%Y", "%Y-%m-%d", "%d-%m-%Y", "%Y-%m-%dT%H:%M:%S"):
        try:
            return dt.datetime.strptime(s[:19] if "T" in s else s, f).date().isoformat()
        except ValueError:
            pass
    return ""


def num(v):
    try:
        return float(str(v).replace(",", ""))
    except ValueError:
        return None


def to_row(rec):
    row = {
        "date": norm_date(pick(rec, "arrival_date", "Arrival_Date")),
        "district": pick(rec, "district", "District").strip(),
        "market": pick(rec, "market", "Market").strip(),
        "commodity": pick(rec, "commodity", "Commodity").strip(),
        "variety": pick(rec, "variety", "Variety").strip(),
        "grade": pick(rec, "grade", "Grade").strip(),
        "min": num(pick(rec, "min_price", "Min_Price", "min_x0020_price")),
        "max": num(pick(rec, "max_price", "Max_Price", "max_x0020_price")),
        "modal": num(pick(rec, "modal_price", "Modal_Price", "modal_x0020_price")),
    }
    if not row["date"] or not row["market"] or not row["commodity"] or not row["modal"]:
        return None
    return row


def fetch_all(resource, filters, page=1000, cap=50000):
    out, offset = [], 0
    while offset < cap and time_left() > 60:
        params = {"limit": page, "offset": offset}
        params.update(filters)
        d = get(resource, params)
        recs = d.get("records", [])
        out.extend(recs)
        total = int(d.get("total", 0) or 0)
        offset += page
        if not recs or offset >= total:
            break
    return out


ERRORS = []


def state_filters(resource):
    """The two resources name their filter fields differently; find one that works."""
    # First a plain call with no filter: shows whether the API answers at all.
    try:
        d = get(resource, {"limit": 1})
        ERRORS.append({"resource": resource, "plain_total": d.get("total"), "keys": list(d.keys())[:12],
                       "message": d.get("message") or d.get("error")})
    except Exception as e:
        ERRORS.append({"resource": resource, "plain_error": str(e)[:300]})
    for f in ({"filters[state.keyword]": STATE}, {"filters[state]": STATE},
              {"filters[State]": STATE}, {"filters[State.keyword]": STATE}):
        if time_left() < 120:
            break
        try:
            d = get(resource, dict(f, limit=1))
            if d.get("records") and int(d.get("total", 0) or 0) > 0:
                return f, d
            ERRORS.append({"filter": f, "total": d.get("total"), "message": d.get("message")})
        except Exception as e:
            ERRORS.append({"filter": f, "error": str(e)[:300]})
    return None, None


def load_existing():
    rows = {}
    for path in glob.glob(os.path.join(RAW, "*.csv")):
        with open(path, newline="", encoding="utf-8") as fh:
            for r in csv.DictReader(fh):
                for k in ("min", "max", "modal"):
                    r[k] = num(r[k]) if r[k] else None
                rows[(r["date"], r["market"], r["commodity"], r["variety"], r["grade"])] = r
    return rows


def save(rows):
    os.makedirs(RAW, exist_ok=True)
    by_month = {}
    for r in rows.values():
        by_month.setdefault(r["date"][:7], []).append(r)
    for month, items in by_month.items():
        items.sort(key=lambda r: (r["date"], r["district"], r["market"], r["commodity"], r["variety"]))
        with open(os.path.join(RAW, month + ".csv"), "w", newline="", encoding="utf-8") as fh:
            w = csv.DictWriter(fh, fieldnames=FIELDS)
            w.writeheader()
            for r in items:
                w.writerow({k: r[k] for k in FIELDS})


def add(rows, recs):
    n = 0
    for rec in recs:
        r = to_row(rec)
        if not r:
            continue
        key = (r["date"], r["market"], r["commodity"], r["variety"], r["grade"])
        if key not in rows:
            n += 1
        rows[key] = r
    return n


def backfill(rows, filters, days):
    """Fill missing past days from the dated history resource."""
    have = {k[0] for k in rows}
    today = dt.date.today()
    added, start = 0, time.time()
    for i in range(1, days + 1):
        day = today - dt.timedelta(days=i)
        if day.isoformat() in have:
            continue
        if time_left() < 120:
            break
        f = dict(filters)
        f["filters[Arrival_Date]"] = day.strftime("%d/%m/%Y")
        try:
            added += add(rows, fetch_all(HISTORY, f, cap=5000))
        except Exception as e:
            print("backfill", day, e, flush=True)
        if i % 5 == 0:
            persist(rows, {"backfill_progress_days": i})
    return added


def build_app_json(rows):
    items = list(rows.values())
    if not items:
        return {"updated": dt.datetime.utcnow().isoformat() + "Z", "latest": [], "series": {}, "monthly": {}, "markets": {}}
    last_date = max(r["date"] for r in items)
    cutoff_latest = (dt.date.fromisoformat(last_date) - dt.timedelta(days=7)).isoformat()

    markets = {}
    latest = {}
    for r in items:
        markets[r["market"]] = r["district"]
        if r["date"] < cutoff_latest:
            continue
        k = (r["market"], r["commodity"])
        if k not in latest or r["date"] > latest[k]["date"]:
            latest[k] = r
    latest_rows = [[r["district"], r["market"], r["commodity"], r["variety"], r["date"],
                    r["min"], r["max"], r["modal"]] for r in latest.values()]
    latest_rows.sort(key=lambda x: (x[0], x[1], x[2]))

    # Statewide median modal price per commodity per day, last 400 days.
    cutoff = (dt.date.fromisoformat(last_date) - dt.timedelta(days=400)).isoformat()
    per_day = {}
    per_month = {}
    for r in items:
        if r["modal"] is None:
            continue
        per_month.setdefault(r["commodity"], {}).setdefault(int(r["date"][5:7]), []).append(r["modal"])
        if r["date"] >= cutoff:
            per_day.setdefault(r["commodity"], {}).setdefault(r["date"], []).append(r["modal"])
    # [date, median price, number of mandi reports that day] - few reports = thin, off-season trade.
    series = {c: [[d, round(statistics.median(v)), len(v)] for d, v in sorted(days.items())]
              for c, days in per_day.items()}
    monthly = {}
    for c, months in per_month.items():
        monthly[c] = [round(statistics.median(months[m])) if m in months else None for m in range(1, 13)]

    return {
        "updated": dt.datetime.utcnow().isoformat(timespec="seconds") + "Z",
        "state": STATE,
        "last_date": last_date,
        "unit": "Rs/quintal",
        "markets": markets,
        "latest": latest_rows,
        "series": series,
        "monthly": monthly,
        "days_of_history": len({r["date"] for r in items}),
    }


def persist(rows, probe):
    save(rows)
    app = build_app_json(rows)
    with open(os.path.join(DATA, "app.json"), "w", encoding="utf-8") as fh:
        json.dump(app, fh, ensure_ascii=False, separators=(",", ":"))
    probe = dict(probe)
    probe["rows_total"] = len(rows)
    probe["last_date"] = app.get("last_date")
    probe["commodities"] = len(app.get("series", {}))
    probe["elapsed_s"] = round(time.time() - START)
    probe["errors"] = ERRORS[-12:]
    with open(os.path.join(DATA, "probe.json"), "w", encoding="utf-8") as fh:
        json.dump(probe, fh, ensure_ascii=False, indent=1)
    print(json.dumps({k: v for k, v in probe.items() if "sample" not in k}), flush=True)


def main():
    if not KEY:
        sys.exit("DATA_GOV_KEY secret is missing")
    probe = {"time": dt.datetime.utcnow().isoformat() + "Z"}
    rows = load_existing()

    try:
        f_daily, sample = state_filters(DAILY)
        probe["daily_filter"] = f_daily
        probe["daily_sample"] = (sample or {}).get("records", [])[:2]
        if f_daily:
            probe["daily_added"] = add(rows, fetch_all(DAILY, f_daily))
    except Exception as e:
        probe["daily_error"] = str(e)
    persist(rows, probe)

    days = int(os.environ.get("BACKFILL_DAYS", "45"))
    if days > 0 and time_left() > 180:
        try:
            f_hist, hsample = state_filters(HISTORY)
            probe["history_filter"] = f_hist
            probe["history_sample"] = (hsample or {}).get("records", [])[:2]
            if f_hist:
                probe["history_added"] = backfill(rows, f_hist, days)
        except Exception as e:
            probe["history_error"] = str(e)
    persist(rows, probe)


if __name__ == "__main__":
    main()
