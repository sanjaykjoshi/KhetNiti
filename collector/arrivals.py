#!/usr/bin/env python3
"""
KhetNiti arrivals collector (runs on the Oracle server in India).

Agmarknet 2.0 (agmarknet.gov.in) publishes, for every mandi, crop and day, the
quantity that arrived and the mandi's quantity-weighted modal price. data.gov.in
does not carry quantities, so this script fetches them from the portal's public
dashboard service and works out a BBY-style reference price:

    for each crop, day and district: drop the top and bottom 10% of prices
    (by quantity), then take the quantity-weighted average of the rest.

Output: $KHETNITI_DATA/arrivals.json (read by collect.py when it builds app.json).
Raw rows: $KHETNITI_DATA/arr/YYYY-MM.csv. Standard library only.
Data: Agmarknet, Directorate of Marketing & Inspection, Govt of India (GODL-India).
"""
import csv
import datetime as dt
import glob
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request

API = "https://api.agmarknet.gov.in/v1/"
STATE = "Haryana"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.environ.get("KHETNITI_DATA", os.path.join(ROOT, "data"))
ARR = os.path.join(DATA, "arr")
DONE = os.path.join(ARR, "done.txt")
START = time.time()
BUDGET = int(os.environ.get("ARR_BUDGET_MIN", "20")) * 60
BACKFILL = int(os.environ.get("ARR_BACKFILL_DAYS", "400"))
GAP = 2.0          # seconds between requests: be gentle with the portal
TRIM = 0.10        # BBY: leave out the top and bottom 10% (by quantity)
FIELDS = ["date", "commodity", "district", "market", "tonnes", "price"]
LOG = []


def note(msg):
    LOG.append(msg)
    print(msg, flush=True)


_last = [0.0]


def call(method, path, body=None):
    wait = GAP - (time.time() - _last[0])
    if wait > 0:
        time.sleep(wait)
    data = json.dumps(body).encode() if body is not None else None
    headers = {"User-Agent": "Mozilla/5.0 (KhetNiti farmer app; Haryana)", "Accept": "application/json"}
    if data is not None:
        headers["Content-Type"] = "application/json"
    delay = 20
    for attempt in range(5):
        _last[0] = time.time()
        req = urllib.request.Request(API + path, data=data, method=method, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=120) as r:
                return json.loads(r.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            if e.code in (429, 502, 503, 504) and attempt < 4:
                time.sleep(delay)
                delay *= 2
                continue
            raise RuntimeError(f"HTTP {e.code} {path}: {e.read()[:200]!r}")
        except Exception as e:  # noqa
            if attempt < 4:
                time.sleep(delay)
                delay *= 2
                continue
            raise RuntimeError(f"{path}: {e}")


def key(s):
    return re.sub(r"[^a-z0-9]", "", (s or "").lower())


def our_names():
    """Agmarknet commodity names used in crops.json (agm lists)."""
    with open(os.path.join(ROOT, "data", "crops.json"), encoding="utf-8") as fh:
        crops = json.load(fh)
    names = []
    for c in crops.get("crops", []):
        for n in c.get("agm", []):
            if n not in names:
                names.append(n)
    return names


def masters():
    f = call("GET", "daily-price-arrival/filters")
    d = f.get("data", f)
    cmdt = d.get("cmdt_data") or []
    states = d.get("state_data") or []
    hr = None
    for s in states:
        if key(s.get("state_name") or s.get("name")) == key(STATE):
            hr = s.get("state_id") or s.get("id")
    ids, names = {}, {}
    wanted = our_names()
    by_key = {}
    for c in cmdt:
        nm = c.get("cmdt_name") or c.get("name") or ""
        by_key.setdefault(key(nm), (c.get("cmdt_id") or c.get("id"), nm))
    missing = []
    for w in wanted:
        k = key(w)
        hit = by_key.get(k)
        if not hit:  # e.g. "Bhindi(Ladies Finger)" vs "Bhindi (Ladies Finger)" or a shorter name
            for kk, v in by_key.items():
                if len(kk) >= 4 and (kk.startswith(k) or k.startswith(kk)):
                    hit = v
                    break
        if hit and hit[0] is not None:
            ids[w] = hit[0]
            names[key(hit[1])] = w
        else:
            missing.append(w)
    if missing:
        note("not on Agmarknet 2.0 list: " + ", ".join(missing))
    return hr, ids, names


def fetch_day(day, cmdt_ids, hr):
    """All Haryana mandi rows for our crops on one day."""
    body = {"dashboard": "market_details_sp", "commodity": sorted(set(cmdt_ids)), "date": day,
            "limit": 500, "format": "json"}
    if hr is not None:
        body["state"] = [hr]
    out, page = [], 1
    while True:
        body["page"] = page
        r = call("POST", "dashboard-data/", body)
        data = r.get("data") or {}
        recs = (data.get("records") if isinstance(data, dict) else data) or []
        out += recs
        nxt = (r.get("pagination") or {}).get("next_page")
        if not nxt or not recs or page >= 40:
            return out
        page += 1


def num(v):
    try:
        return float(str(v).replace(",", ""))
    except Exception:  # noqa
        return None


def to_rows(day, recs, names):
    rows = []
    for x in recs:
        if key(x.get("state_name")) != key(STATE):
            continue
        if x.get("status") and "non" in str(x.get("status")).lower():
            continue
        t, p = num(x.get("arrival_qty")), num(x.get("modal_price_wt"))
        if not t or not p or t <= 0 or p < 1:
            continue
        ours = names.get(key(x.get("cmdt_name")))
        if not ours:
            continue
        rows.append({"date": day, "commodity": ours, "district": (x.get("district_name") or "").strip(),
                     "market": (x.get("mkt_name") or "").strip(), "tonnes": round(t, 3), "price": round(p)})
    return rows


def load():
    rows = []
    for f in sorted(glob.glob(os.path.join(ARR, "*.csv"))):
        with open(f, encoding="utf-8") as fh:
            for r in csv.DictReader(fh):
                r["tonnes"] = float(r["tonnes"])
                r["price"] = float(r["price"])
                rows.append(r)
    return rows


def save_month(month, rows):
    path = os.path.join(ARR, month + ".csv")
    with open(path, "w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, fieldnames=FIELDS)
        w.writeheader()
        for r in sorted(rows, key=lambda r: (r["date"], r["commodity"], r["district"], r["market"])):
            w.writerow({k: r[k] for k in FIELDS})


def store(day, new_rows):
    """Replace one day's rows in its month file."""
    month = day[:7]
    path = os.path.join(ARR, month + ".csv")
    rows = []
    if os.path.exists(path):
        with open(path, encoding="utf-8") as fh:
            rows = [r for r in csv.DictReader(fh) if r["date"] != day]
    save_month(month, rows + new_rows)


def bby_rate(items):
    """items: [(price, tonnes)]. Drop top and bottom 10% by quantity, weighted mean of the rest."""
    items = sorted((p, t) for p, t in items if t > 0)
    total = sum(t for _, t in items)
    if total <= 0:
        return None
    lo, hi = total * TRIM, total * (1 - TRIM)
    acc = wsum = wq = 0.0
    for p, t in items:
        a, b = acc, acc + t
        keep = max(0.0, min(b, hi) - max(a, lo))
        wsum += p * keep
        wq += keep
        acc = b
    if wq <= 0:  # a single mandi: nothing to trim
        return sum(p * t for p, t in items) / total
    return wsum / wq


def build(rows):
    if not rows:
        return {"updated": dt.datetime.utcnow().isoformat(timespec="seconds") + "Z", "state": {}, "district": {}}
    last = max(r["date"] for r in rows)
    cutoff = (dt.date.fromisoformat(last) - dt.timedelta(days=400)).isoformat()
    by_state, by_dist = {}, {}
    for r in rows:
        if r["date"] < cutoff:
            continue
        by_state.setdefault(r["commodity"], {}).setdefault(r["date"], []).append((r["price"], r["tonnes"]))
        by_dist.setdefault(r["commodity"], {}).setdefault(r["district"], {}).setdefault(r["date"], []) \
            .append((r["price"], r["tonnes"]))
    state = {}
    for c, days in by_state.items():
        pts = []
        for d in sorted(days):
            rate = bby_rate(days[d])
            if rate:
                pts.append([d, round(rate), round(sum(t for _, t in days[d]), 2), len(days[d])])
        state[c] = pts
    district = {}
    recent = (dt.date.fromisoformat(last) - dt.timedelta(days=60)).isoformat()
    for c, dists in by_dist.items():
        for dname, days in dists.items():
            pts = []
            for d in sorted(days):
                if d < recent:
                    continue
                rate = bby_rate(days[d])
                if rate:
                    pts.append([d, round(rate), round(sum(t for _, t in days[d]), 2), len(days[d])])
            if pts:
                district.setdefault(c, {})[dname] = pts
    # Per-mandi rows of the last 7 days (to show tonnes next to each mandi price).
    wk = (dt.date.fromisoformat(last) - dt.timedelta(days=7)).isoformat()
    mandi = [[r["district"], r["market"], r["commodity"], r["date"], r["price"], r["tonnes"]]
             for r in rows if r["date"] >= wk]
    return {"updated": dt.datetime.utcnow().isoformat(timespec="seconds") + "Z", "last_date": last,
            "method": "BBY: top and bottom 10% by quantity left out, quantity-weighted average",
            "unit": "Rs/quintal; arrivals in tonnes",
            "state": state, "district": district, "mandi": mandi}


def main():
    os.makedirs(ARR, exist_ok=True)
    done = set()
    if os.path.exists(DONE):
        done = set(open(DONE).read().split())
    probe = {"time": dt.datetime.utcnow().isoformat(timespec="seconds") + "Z"}
    try:
        hr, ids, names = masters()
        probe["haryana_id"] = hr
        probe["crops_found"] = len(ids)
    except Exception as e:  # noqa
        probe["error"] = "masters: " + str(e)
        print(json.dumps(probe), flush=True)
        write(probe)
        return
    today = dt.date.today()
    # The last 4 days are always fetched again (mandis report late); older days once.
    days = [(today - dt.timedelta(days=i)).isoformat() for i in range(0, BACKFILL + 1)]
    fetched = added = 0
    for i, day in enumerate(days):
        if i >= 4 and day in done:
            continue
        if time.time() - START > BUDGET:
            break
        try:
            recs = fetch_day(day, list(ids.values()), hr)
            new = to_rows(day, recs, names)
            store(day, new)
            fetched += 1
            added += len(new)
            if i >= 4:
                done.add(day)
                with open(DONE, "a") as fh:
                    fh.write(day + "\n")
            if fetched % 10 == 0:
                note(f"{day}: {fetched} days fetched, {added} Haryana rows")
        except Exception as e:  # noqa
            note(f"{day}: {e}")
            if "HTTP 4" in str(e) and fetched == 0:
                break
    probe["days_fetched"] = fetched
    probe["rows_added"] = added
    probe["days_stored"] = len(done)
    write(probe)


def write(probe):
    rows = load()
    out = build(rows)
    out["probe"] = dict(probe, rows_total=len(rows), log=LOG[-15:])
    with open(os.path.join(DATA, "arrivals.json"), "w", encoding="utf-8") as fh:
        json.dump(out, fh, ensure_ascii=False, separators=(",", ":"))
    print(json.dumps(out["probe"]), flush=True)


if __name__ == "__main__":
    sys.exit(main())
