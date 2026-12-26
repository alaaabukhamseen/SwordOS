#!/usr/bin/env bash
# SwordOS launcher benchmark: cold start, warm return, drawer open/close,
# drawer scrolling, page swipes and memory. Same steps every run.
#
# Needs: unlocked phone, SwordOS installed, one Android device on adb.
# Changes on the phone (reverted): "stay awake while charging" during the run;
# the launcher process is force-stopped between cold starts.
#
# Usage: benchmarks/launcher_perf.sh <label>
set -uo pipefail
LABEL="${1:?usage: launcher_perf.sh <label>}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/benchmarks/results/launcher-${LABEL}-$(date +%Y%m%d-%H%M%S)"
mkdir -p "$OUT"
PKG=os.sword.launcher
ACT=$PKG/.HomeActivity
s() { adb shell "$@" </dev/null | tr -d '\r'; }

[[ "$(adb get-state 2>/dev/null)" == device ]] || { echo "no adb device" >&2; exit 1; }
[[ "$(s dumpsys window)" == *"isKeyguardShowing=false"* ]] || { echo "unlock the phone first" >&2; exit 1; }
stay=$(s settings get global stay_on_while_plugged_in)
trap 's settings put global stay_on_while_plugged_in "$stay"' EXIT
s settings put global stay_on_while_plugged_in 7
s input keyevent KEYCODE_WAKEUP

s dumpsys package $PKG | grep -m1 versionName > "$OUT/version.txt"

# 1. cold start (process killed every time). As the default home app Android
#    restarts it by itself, so time it from the system's "Displayed" log line.
for i in $(seq 1 10); do
  t=$(s date "+%s.000")
  s am force-stop $PKG
  s input keyevent KEYCODE_HOME
  sleep 3
  s "logcat -d -b system,main -T '$t'" | grep -m1 "Displayed $PKG/" |
    sed -E 's/.*\+//; s/ .*//' |
    awk -F's' '{ if (NF>2) print $1*1000+$2+0; else print $1+0 }'
done > "$OUT/cold.txt"
# force-stopping the default home can drop Android's "preferred home" choice
# (Home then shows a chooser), so set it again if SwordOS holds the home role.
[[ "$(s cmd role get-role-holders android.app.role.HOME)" == "$PKG" ]] && s cmd package set-home-activity $ACT >/dev/null

# 2. warm return: Settings in front, then back to the home screen
for i in $(seq 1 8); do
  s am start -W -n com.android.settings/.Settings >/dev/null; sleep 1.5
  s am start -W -n $ACT | awk '/TotalTime/{print $2}'; sleep 1.5
done > "$OUT/warm.txt"

frames() {   # $1 = name; runs the interaction function $2 between reset and dump
  s dumpsys gfxinfo $PKG reset >/dev/null
  "$2"
  s dumpsys gfxinfo $PKG > "$OUT/gfx_$1.txt"
}
drawer_cycles() { for i in $(seq 1 8); do s input swipe 270 1000 270 350 150; sleep 0.9; s input keyevent KEYCODE_BACK; sleep 0.9; done; }
drawer_scroll() { for i in $(seq 1 6); do s input swipe 270 1100 270 780 300; sleep 0.8; s input swipe 270 1100 270 780 300; sleep 0.8; s input swipe 270 800 270 1100 300; sleep 0.8; done; }
library()       { for i in $(seq 1 8); do s input swipe 100 700 440 700 150; sleep 0.8; s input swipe 440 700 100 700 150; sleep 0.8; s input keyevent KEYCODE_BACK; sleep 0.3; done; }

s am start -W -S -n $ACT >/dev/null; sleep 3
frames drawer drawer_cycles
s input swipe 270 1000 270 350 150; sleep 1.2
frames scroll drawer_scroll
s input keyevent KEYCODE_BACK; sleep 0.5; s input keyevent KEYCODE_BACK; sleep 1
s am start -W -n $ACT >/dev/null; sleep 1
frames library library

# 3. memory after the interactions, then idle CPU
s am start -W -n $ACT >/dev/null; sleep 3
s dumpsys meminfo $PKG > "$OUT/meminfo.txt"
s "top -b -n 1 -q -o PID,%CPU,NAME -p \$(pidof $PKG)" > "$OUT/idle_cpu.txt"
s logcat -d -b crash | grep -c $PKG > "$OUT/crashes.txt" || true

python3 -I - "$OUT" <<'EOF' | tee "$OUT/summary.txt"
import re, statistics as st, sys, pathlib
d = pathlib.Path(sys.argv[1])
for n in ("cold", "warm"):
    v = [int(x) for x in (d / f"{n}.txt").read_text().split()]
    if v: print(f"{n}_start_ms      median {st.median(v):.0f}  min {min(v)}  max {max(v)}  n={len(v)}")
for n in ("drawer", "scroll", "library"):
    t = (d / f"gfx_{n}.txt").read_text()
    def g(p):
        m = re.search(p, t); return m.group(1) if m else "?"
    print(f"{n:7s} frames {g(r'Total frames rendered: (\d+)'):>5}  janky {g(r'Janky frames: \d+ \(([\d.]+)%'):>6}%  "
          f"p50 {g(r'50th percentile: (\d+)ms'):>3}  p90 {g(r'90th percentile: (\d+)ms'):>3}  "
          f"p99 {g(r'99th percentile: (\d+)ms'):>3}  slowUI {g(r'Number Slow UI thread: (\d+)'):>4}  "
          f"slowDraw {g(r'Number Slow issue draw commands: (\d+)'):>4}")
m = re.search(r"TOTAL PSS:\s+(\d+)", (d / "meminfo.txt").read_text())
if m: print(f"memory_pss_mb    {int(m.group(1))/1024:.1f}")
print("crashes         ", (d / "crashes.txt").read_text().strip())
EOF
echo "$OUT"
