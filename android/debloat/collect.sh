#!/usr/bin/env bash
# Read-only: collect the package evidence used by inventory.py.
# Usage: android/debloat/collect.sh <out_dir>
set -euo pipefail
OUT="${1:?out dir}"; mkdir -p "$OUT"; cd "$OUT"
s() { adb shell "$@" | tr -d '\r'; }
s pm list packages -f -U -s > sys.txt
s pm list packages -d > disabled.txt
s pm list packages -3 -f > user.txt
s cmd package query-receivers --brief -a android.intent.action.BOOT_COMPLETED | grep / | sed -E "s/^\s+//" | cut -d/ -f1 | sort | uniq -c > boot_rx.txt
s cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER | grep / | sed -E "s/^\s+//" | cut -d/ -f1 | sort -u > launcher.txt
s ps -A -o RSS,NAME > ps.txt
s dumpsys package packages > dumpsys_pkgs.txt
s cmd overlay list > overlays.txt
s dumpsys deviceidle whitelist > idle_whitelist.txt
echo "collected into $OUT"
