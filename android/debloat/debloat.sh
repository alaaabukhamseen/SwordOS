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
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
s() { adb shell "$@" </dev/null | tr -d '\r'; }

# Never touched, whatever a profile says: core OS, telephony, connectivity,
# GMS/Play, input, launcher fallback, security and setup components.
PROTECTED_RE='^(android|com\.android\.(systemui|phone|settings|shell|server\..*|providers\..*|networkstack.*|permissioncontroller|packageinstaller|bluetooth|nfc|se|ims.*|carrierconfig|cellbroadcast.*|emergency|stk|inputdevices|keychain|externalstorage|location.*|wifi.*|connectivity.*|tethering.*|devicelock.*|intentresolver|credentialmanager|mtp|documentsui|localtransport|dynsystem|ons|vpndialogs|captiveportallogin|bips|printspooler|sharedstorage|backupconfirm|storagemanager|role|adservices.*|rkpd|healthconnect.*|media.*|internal\..*)|com\.google\.android\.(gms|gsf|gms\..*|packageinstaller|permissioncontroller|networkstack.*|go\.networkstack|ext\..*|providers\..*|setupwizard|cellbroadcast.*|configupdater|inputmethod\.latin|webview|go\.documentsui|connectivity\..*|wifi\..*|devicelockcontroller)|com\.android\.vending|com\.spreadtrum\.ims|com\.unisoc\.(phone|wifi|networksliceserver)|com\.sprd\.android\..*|com\.unisoc\.android\..*|com\.transsion\.itel\.launcher|com\.sh\.smart\.caller|com\.transsion\.systemupdate|com\.google\.android\.apps\.(messaging|safetyhub)|com\.android\.chrome|com\.transsion\.(tranengine|hamal|succ|sru|nephilim|teop|spl|spld|resolver|ossettingsext|thub\..*|keyguardclock)|com\.unisoc(\..*)?|com\.sprd\..*|com\.spreadtrum\..*|com\.transsion)$'

profile_pkgs() { awk 'NF && $1 !~ /^#/ {print $1}' "$1"; }
valid_pkg() { [[ "$1" =~ ^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)*$ ]]; }
enabled_state() {
  s dumpsys package "$1" | sed -nE 's/^ *User 0:.* enabled=([0-9]+)( .*|$)/\1/p'
}
restore_pkg() {
  local pkg="$1" before="$2" action
  valid_pkg "$pkg" || { echo "Invalid package: $pkg" >&2; return 1; }
  [[ ! "$pkg" =~ $PROTECTED_RE ]] || { echo "SKIP protected  $pkg"; return 0; }
  case "$before" in
    default) action=default-state ;;
    enabled) action=enable ;; # also supports older backup files
    *) echo "Unknown previous state: $before" >&2; return 1 ;;
  esac
  s pm "$action" --user 0 "$pkg"
}

check_device() { [[ "$(adb get-state 2>/dev/null)" == device ]] || { echo "no adb device" >&2; exit 1; }; }

cmd="${1:-plan}"; arg="${2:-}"
case "$cmd" in
  plan|apply)
    [[ -f "$arg" ]] || { echo "profile file required" >&2; exit 2; }
    check_device
    installed=$(s pm list packages --user 0 | sed 's/^package://')
    disabled=$(s pm list packages -d --user 0 | sed 's/^package://')
    state=""
    if [[ "$cmd" == apply ]]; then
      mkdir -p "$ROOT/backups/debloat"
      state=$(mktemp "$ROOT/backups/debloat/state-$(date +%Y%m%d-%H%M%S)-XXXXXXXX.tsv")
      echo -e "# profile=$arg\n# fingerprint=$(s getprop ro.build.fingerprint)" > "$state"
    fi
    n=0; failed=0
    while read -r p; do
      valid_pkg "$p" || { echo "Invalid package: $p" >&2; exit 2; }
      if [[ "$p" =~ $PROTECTED_RE ]]; then echo "SKIP protected  $p"; continue; fi
      if ! grep -Fxq "$p" <<<"$installed"; then echo "SKIP missing    $p"; continue; fi
      if grep -Fxq "$p" <<<"$disabled"; then echo "SKIP disabled   $p"; continue; fi
      if [[ "$cmd" == plan ]]; then echo "WOULD disable   $p"; n=$((n+1)); continue; fi
      case "$(enabled_state "$p")" in
        0) before=default ;;
        1) before=enabled ;;
        *) echo "SKIP unknown or disabled state  $p" >&2; failed=1; continue ;;
      esac
      printf '%s\t%s\n' "$p" "$before" >> "$state"
      if out=$(s pm disable-user --user 0 "$p" 2>&1) && [[ "$out" == *"disabled-user"* ]]; then
        echo "DISABLED        $p"; n=$((n+1))
      else
        echo "FAILED          $p : $out"; failed=1  # retain recovery entry if ADB lost the reply
      fi
    done < <(profile_pkgs "$arg")
    echo "$cmd: $n package(s)"
    if [[ "$cmd" == apply && $n -gt 0 ]]; then
      # PackageManager persists enabled-state to disk asynchronously; an
      # immediate `adb reboot` loses it (observed 2026-12-13). Wait, then verify.
      echo "waiting 45 s for the package state to be written to disk..."; sleep 45
      for p in $(grep -vE '^#' "$state" | cut -f1); do
        st=$(enabled_state "$p") || st=unknown
        [[ "$st" == 3 ]] || { echo "NOT DISABLED   $p (state $st)"; failed=1; }
      done
      (( failed )) && echo "WARNING: some packages are not disabled" || echo "verified: all disabled (state 3)"
    fi
    if [[ -n "$state" ]]; then echo "state saved: $state (restore with: $0 restore $state)"; fi
    exit "$failed"
    ;;
  restore)
    [[ -f "$arg" ]] || { echo "state file required" >&2; exit 2; }
    check_device
    while read -r p before; do
      [[ -z "$p" || "$p" == \#* ]] && continue
      restore_pkg "$p" "$before"
    done < "$arg"
    ;;
  restore-all)
    [[ -f "$arg" ]] || { echo "profile file required" >&2; exit 2; }
    check_device
    while read -r p; do restore_pkg "$p" enabled; done < <(profile_pkgs "$arg")
    ;;
  *) sed -n '2,16p' "$0"; exit 2 ;;
esac
