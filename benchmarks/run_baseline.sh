#!/usr/bin/env bash
# SwordOS — repeatable performance benchmark for the itel A50C.
#
# Run the identical script on stock and on every SwordOS change, so numbers
# are comparable. Results go to benchmarks/results/<label>-<timestamp>/ and
# are summarised by benchmarks/summarize.py.
#
# What it touches on the phone (all reverted / temporary):
#   * reboots the phone once (normal reboot, for boot-time measurement)
#   * sets "stay awake while charging" during the run, restores original value
#   * writes temp files in /data/local/tmp for the I/O test, then deletes them
#   * force-stops the test apps between launches (no data is cleared)
#
# Usage: benchmarks/run_baseline.sh <label> [--no-reboot] [--min-battery N]
set -uo pipefail

LABEL="${1:?usage: run_baseline.sh <label> [--no-reboot] [--min-battery N]}"; shift
REBOOT=1; MIN_BATT=80
while [[ $# -gt 0 ]]; do
  case "$1" in
    --no-reboot) REBOOT=0 ;;
    --min-battery) MIN_BATT="$2"; shift ;;
    *) echo "unknown arg $1" >&2; exit 2 ;;
  esac; shift
done

ADB="${ADB:-adb}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/benchmarks/results/${LABEL}-$(date +%Y%m%d-%H%M%S)"
mkdir -p "$OUT"
sh_() { "$ADB" shell "$@" | tr -d '\r'; }
log() { echo "[$(date +%H:%M:%S)] $*" | tee -a "$OUT/run.log"; }

IDLE_SECS=180
LAUNCH_RUNS=5
LAUNCH_APPS=(
  com.android.settings/.Settings
  com.transsion.calculator/.Calculator
  com.transsion.deskclock/.DeskClock
  com.google.android.apps.messaging/.ui.ConversationListActivity
  com.android.chrome/com.google.android.apps.chrome.Main
  com.transsion.camera/com.android.camera.CameraLauncher
  com.android.vending/.AssetBrowserActivity
)

# ---- preconditions ----------------------------------------------------------
[[ "$("$ADB" get-state 2>/dev/null)" == device ]] || { echo "no adb device" >&2; exit 1; }
batt=$(sh_ dumpsys battery | awk '/ level:/{print $2}')
if (( batt < MIN_BATT )); then
  echo "Battery $batt% < $MIN_BATT%. Charge first (or pass --min-battery)." >&2; exit 1
fi
log "label=$LABEL battery=$batt% out=$OUT"
sh_ getprop ro.build.fingerprint > "$OUT/fingerprint.txt"
sh_ dumpsys battery > "$OUT/battery_start.txt"

orig_stayon=$(sh_ settings get global stay_on_while_plugged_in)
restore() { "$ADB" shell settings put global stay_on_while_plugged_in "$orig_stayon" >/dev/null 2>&1; "$ADB" shell rm -f /data/local/tmp/swb_a /data/local/tmp/swb_b >/dev/null 2>&1; }
trap restore EXIT

wait_unlocked() {
  log "Waiting for the phone to be unlocked (unlock it on screen if prompted)..."
  # NB: no `| grep -q` here: with pipefail, grep -q exiting early makes the
  # pipeline fail (SIGPIPE upstream) even when the pattern matched.
  until [[ "$(sh_ getprop sys.user.0.ce_available)" == true ]] && \
        [[ "$(sh_ dumpsys window)" == *"isKeyguardShowing=false"* ]] && \
        [[ "$(sh_ dumpsys power)" == *"mWakefulness=Awake"* ]]; do
    sh_ input keyevent KEYCODE_WAKEUP >/dev/null 2>&1; sleep 3
  done
}

# ---- 1. boot time -----------------------------------------------------------
if (( REBOOT )); then
  log "Rebooting for boot-time measurement"
  t0=$(date +%s.%N)
  "$ADB" reboot
  "$ADB" wait-for-device
  until [[ "$(sh_ getprop sys.boot_completed)" == 1 ]]; do sleep 0.5; done
  t1=$(date +%s.%N)
  echo "wall_reboot_to_boot_completed_s $(echo "$t1 - $t0" | bc)" > "$OUT/boot_wall.txt"
  sh_ logcat -b events -d | grep -E "boot_progress|sf_stop_bootanim|wm_boot_animation_done" > "$OUT/boot_events.txt"
  sh_ getprop | grep -E "ro.boottime|boot" > "$OUT/boot_props.txt"
  log "boot_completed after $(cut -d' ' -f2 "$OUT/boot_wall.txt") s"
fi

sh_ settings put global stay_on_while_plugged_in 7
wait_unlocked
sh_ pm list packages -d | sort > "$OUT/disabled_packages.txt"
log "disabled packages after boot: $(wc -l < "$OUT/disabled_packages.txt")"
sh_ input keyevent KEYCODE_HOME

# ---- 2. idle memory / cpu ---------------------------------------------------
log "Idling ${IDLE_SECS}s on the home screen (do not touch the phone)"
sleep $((IDLE_SECS - 60))
sh_ cat /proc/stat | head -1 > "$OUT/cpu_stat_a.txt"
sleep 60
sh_ cat /proc/stat | head -1 > "$OUT/cpu_stat_b.txt"
sh_ cat /proc/meminfo > "$OUT/meminfo_idle.txt"
sh_ dumpsys meminfo > "$OUT/dumpsys_meminfo_idle.txt"
sh_ ps -A -o PID,RSS,NAME > "$OUT/ps_idle.txt"
sh_ cat /proc/uptime > "$OUT/uptime_idle.txt"

# ---- 3. app cold-launch times ----------------------------------------------
log "App launches: ${#LAUNCH_APPS[@]} apps x $LAUNCH_RUNS runs (process-cold, -S)"
: > "$OUT/launch.tsv"
for comp in "${LAUNCH_APPS[@]}"; do
  for i in $(seq 1 $LAUNCH_RUNS); do
    r=$(sh_ am start -W -S -n "$comp" 2>&1)
    tt=$(awk '/TotalTime/{print $2}' <<<"$r"); wt=$(awk '/WaitTime/{print $2}' <<<"$r")
    st=$(awk '/LaunchState/{print $2}' <<<"$r")
    printf "%s\t%s\t%s\t%s\t%s\n" "$comp" "$i" "${tt:-NA}" "${wt:-NA}" "${st:-NA}" >> "$OUT/launch.tsv"
    sleep 2; sh_ input keyevent KEYCODE_HOME; sleep 3
  done
done
sh_ cat /proc/meminfo > "$OUT/meminfo_after_launch.txt"

# ---- 4. UI smoothness (Settings scroll) ------------------------------------
log "Scroll smoothness test (Settings)"
sh_ am start -W -S -n com.android.settings/.Settings >/dev/null; sleep 3
sh_ dumpsys gfxinfo com.android.settings reset >/dev/null
for i in $(seq 1 10); do sh_ input swipe 270 950 270 300 250; sleep 0.6; sh_ input swipe 270 300 270 950 250; sleep 0.6; done
sh_ dumpsys gfxinfo com.android.settings > "$OUT/gfxinfo_settings.txt"
sh_ input keyevent KEYCODE_HOME

# ---- 5. storage I/O --------------------------------------------------------
# No O_DIRECT in toybox dd and no root to drop caches: write A (fsync), then
# write B large enough to push A out of page cache, then read A.
log "Storage I/O test (writes ~2.5 GB of temp data to /data/local/tmp)"
sh_ "dd if=/dev/zero of=/data/local/tmp/swb_a bs=1048576 count=1024 conv=fsync 2>&1" > "$OUT/io_write.txt"
sh_ "dd if=/dev/zero of=/data/local/tmp/swb_b bs=1048576 count=1536 conv=fsync 2>&1" > "$OUT/io_flush.txt"
sh_ "dd if=/data/local/tmp/swb_a of=/dev/null bs=1048576 2>&1" > "$OUT/io_read.txt"
sh_ rm -f /data/local/tmp/swb_a /data/local/tmp/swb_b

sh_ dumpsys battery > "$OUT/battery_end.txt"
log "Done. Summarising."
python3 -I "$ROOT/benchmarks/summarize.py" "$OUT" | tee "$OUT/summary.txt"
