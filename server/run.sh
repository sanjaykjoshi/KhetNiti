#!/bin/bash
# KhetNiti price job: fetch Haryana prices, then publish to the Oracle bucket.
# Runs from cron three times a day. Settings come from /etc/khetniti.env.
set -u
source /etc/khetniti.env
export DATA_GOV_KEY KHETNITI_DATA=/var/lib/khetniti BACKFILL_DAYS=400 BUDGET_MIN=25
LOG=/var/log/khetniti.log
mkdir -p "$KHETNITI_DATA"
cd /opt/khetniti && git pull -q origin main >>"$LOG" 2>&1
echo "=== $(date -u) run" >>"$LOG"
# Arrival quantities from Agmarknet 2.0 (for the BBY-style weighted district rate), then prices.
ARR_BUDGET_MIN=20 python3 collector/arrivals.py >>"$LOG" 2>&1
python3 collector/collect.py >>"$LOG" 2>&1
# Publish (an object-write link to the bucket ends with /o/)
for f in app.json probe.json; do
  [ -s "$KHETNITI_DATA/$f" ] && curl -sS -X PUT -H "Content-Type: application/json" \
    --data-binary @"$KHETNITI_DATA/$f" "${UPLOAD_URL}${f/app.json/haryana.json}" >>"$LOG" 2>&1
done
curl -sS -X PUT -H "Content-Type: application/json" \
  --data-binary @/opt/khetniti/data/crops.json "${UPLOAD_URL}crops.json" >>"$LOG" 2>&1
echo "=== $(date -u) done" >>"$LOG"
tail -n 2000 "$LOG" > "$LOG.tmp" && mv "$LOG.tmp" "$LOG"
