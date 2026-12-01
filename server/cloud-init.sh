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

# The free server has only 1 GB of memory: add 2 GB of swap first so it never freezes
if [ ! -f /swapfile ]; then
  fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
  echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

# Ubuntu already has git, python3 and curl; install only what is missing
for t in git python3 curl; do
  command -v $t >/dev/null || NEED="$NEED $t"
done
if [ -n "$NEED" ]; then
  if command -v apt-get >/dev/null; then apt-get update -y && apt-get install -y $NEED
  else dnf install -y --setopt=install_weak_deps=False $NEED; fi
fi
git clone https://github.com/sanjaykjoshi/KhetNiti /opt/khetniti
chmod +x /opt/khetniti/server/run.sh

# 09:30, 14:30 and 20:30 India time (server clock is UTC)
cat > /etc/cron.d/khetniti <<CRON
0 4,9,15 * * * root /opt/khetniti/server/run.sh
CRON
chmod 644 /etc/cron.d/khetniti

# First run straight away
nohup /opt/khetniti/server/run.sh >/dev/null 2>&1 &
