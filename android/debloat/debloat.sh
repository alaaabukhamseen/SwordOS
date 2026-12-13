#!/usr/bin/env bash
# SwordOS debloat tool — reversible, per-user (user 0) package disabling.
#
# Mechanism: `pm disable-user --user 0 <pkg>` stops the app and blocks it from
# running. APK, data and system partitions are untouched; OTA updates still
# work; `pm enable <pkg>` restores it. A factory reset also restores everything.
#
#   debloat.sh plan    <profile>       show what would change (default, no-op)
#   debloat.sh apply   <profile>       disable packages; saves a state file first
#   debloat.sh restore <state-file>    re-enable exactly what apply disabled
#   debloat.sh restore-all <profile>   re-enable every package in the profile
#
# Profile format: one package per line, "#" comments; first token = package.
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
s() { adb shell "$@" </dev/null | tr -d '\r'; }

# Never touched, whatever a profile says: core OS, telephony, connectivity,
# GMS/Play, input, launcher fallback, security and setup components.
PROTECTED_RE='^(android|com\.android\.(systemui|phone|settings|shell|server\..*|providers\..*|networkstack.*|permissioncontroller|packageinstaller|bluetooth|nfc|se|ims.*|carrierconfig|cellbroadcast.*|emergency|stk|inputdevices|keychain|externalstorage|location.*|wifi.*|connectivity.*|tethering.*|devicelock.*|intentresolver|credentialmanager|mtp|documentsui|localtransport|dynsystem|ons|vpndialogs|captiveportallogin|bips|printspooler|sharedstorage|backupconfirm|storagemanager|role|adservices.*|rkpd|healthconnect.*|media.*|internal\..*)|com\.google\.android\.(gms|gsf|gms\..*|packageinstaller|permissioncontroller|networkstack.*|go\.networkstack|ext\..*|providers\..*|setupwizard|cellbroadcast.*|configupdater|inputmethod\.latin|webview|go\.documentsui|connectivity\..*|wifi\..*|devicelockcontroller)|com\.android\.vending|com\.spreadtrum\.ims|com\.unisoc\.(phone|wifi|networksliceserver)|com\.sprd\.android\..*|com\.unisoc\.android\..*|com\.transsion\.itel\.launcher|com\.sh\.smart\.caller|com\.transsion\.systemupdate|com\.google\.android\.apps\.(messaging|safetyhub)|com\.android\.chrome|com\.transsion\.(tranengine|hamal|succ|sru|nephilim|teop|spl|spld|resolver|ossettingsext|thub\..*|keyguardclock)|com\.unisoc(\..*)?|com\.sprd\..*|com\.spreadtrum\..*|com\.transsion)$'

profile_pkgs() { grep -vE '^\s*(#|$)' "$1" | awk '{print $1}'; }

check_device() { [[ "$(adb get-state 2>/dev/null)" == device ]] || { echo "no adb device" >&2; exit 1; }; }

cmd="${1:-plan}"; arg="${2:-}"
case "$cmd" in
  plan|apply)
    [[ -f "$arg" ]] || { echo "profile file required" >&2; exit 2; }
    check_device
    installed=$(s pm list packages | sed 's/^package://')
    disabled=$(s pm list packages -d | sed 's/^package://')
    state=""
    if [[ "$cmd" == apply ]]; then
      mkdir -p "$ROOT/backups/debloat"
      state="$ROOT/backups/debloat/state-$(date +%Y%m%d-%H%M%S).tsv"
      echo -e "# profile=$arg\n# fingerprint=$(s getprop ro.build.fingerprint)" > "$state"
    fi
    n=0
    for p in $(profile_pkgs "$arg"); do
      if [[ "$p" =~ $PROTECTED_RE ]]; then echo "SKIP protected  $p"; continue; fi
      if ! grep -qx "$p" <<<"$installed"; then echo "SKIP missing    $p"; continue; fi
      if grep -qx "$p" <<<"$disabled"; then echo "SKIP disabled   $p"; continue; fi
      if [[ "$cmd" == plan ]]; then echo "WOULD disable   $p"; n=$((n+1)); continue; fi
      echo -e "$p\tenabled" >> "$state"
      if out=$(s pm disable-user --user 0 "$p" 2>&1) && [[ "$out" == *"disabled-user"* ]]; then
        echo "DISABLED        $p"; n=$((n+1))
      else
        echo "FAILED          $p : $out"; sed -i "/^$p\t/d" "$state"
      fi
    done
    echo "$cmd: $n package(s)"
    if [[ "$cmd" == apply && $n -gt 0 ]]; then
      # PackageManager persists enabled-state to disk asynchronously; an
      # immediate `adb reboot` loses it (observed 2026-12-13). Wait, then verify.
      echo "waiting 45 s for the package state to be written to disk..."; sleep 45
      bad=0
      for p in $(grep -vE '^#' "$state" | cut -f1); do
        st=$(s dumpsys package "$p" | grep -m1 -oE 'User 0:.*enabled=[0-9]+' | grep -oE '[0-9]+$')
        [[ "$st" == 3 ]] || { echo "NOT DISABLED   $p (state $st)"; bad=1; }
      done
      (( bad )) && echo "WARNING: some packages are not disabled" || echo "verified: all disabled (state 3)"
    fi
    if [[ -n "$state" ]]; then echo "state saved: $state (restore with: $0 restore $state)"; fi
    ;;
  restore)
    [[ -f "$arg" ]] || { echo "state file required" >&2; exit 2; }
    check_device
    grep -vE '^#' "$arg" | cut -f1 | while read -r p; do
      [[ -n "$p" ]] && echo "$(s pm enable --user 0 "$p" 2>&1)"
    done
    ;;
  restore-all)
    [[ -f "$arg" ]] || { echo "profile file required" >&2; exit 2; }
    check_device
    for p in $(profile_pkgs "$arg"); do echo "$(s pm enable --user 0 "$p" 2>&1)"; done
    ;;
  *) sed -n '2,16p' "$0"; exit 2 ;;
esac
