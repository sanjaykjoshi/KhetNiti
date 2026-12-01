#!/bin/bash
# Paste this whole script into Oracle's "Initialization script" (cloud-init)
# when creating the KhetNiti server. Replace the two values in quotes first.
DATA_GOV_KEY="PASTE_YOUR_DATA_GOV_KEY"
UPLOAD_URL="PASTE_THE_BUCKET_WRITE_LINK"

cat > /etc/khetniti.env <<ENV
DATA_GOV_KEY="$DATA_GOV_KEY"
UPLOAD_URL="$UPLOAD_URL"
ENV
chmod 600 /etc/khetniti.env

(apt-get update -y && apt-get install -y git python3 curl) || (dnf install -y git python3 curl)
git clone https://github.com/sanjaykjoshi/khetniti /opt/khetniti
chmod +x /opt/khetniti/server/run.sh

# 09:30, 14:30 and 20:30 India time (server clock is UTC)
cat > /etc/cron.d/khetniti <<CRON
0 4,9,15 * * * root /opt/khetniti/server/run.sh
CRON
chmod 644 /etc/cron.d/khetniti

# First run straight away
nohup /opt/khetniti/server/run.sh >/dev/null 2>&1 &
