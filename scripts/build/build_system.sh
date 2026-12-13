#!/usr/bin/env bash
# Build swordos-system.img from the pinned TrebleDroid base. No root needed:
# all edits use e2fsprogs (resize2fs, e2fsck, debugfs) on an image file.
#
#   scripts/build/build_system.sh            -> builds/system/swordos-system-<ver>.img
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
BASE="$ROOT/firmware/base/system-td-arm32_binder64-ab-vanilla-15r26.img.xz"
BASE_SHA=9363ef4376b35597d65f103ee416d60bd106bc5400be2745235c33f4b11e8a1e
VER="$(grep -oP '^ro.swordos.version=\K.*' "$ROOT/android/props/swordos.prop")"
OUTDIR="$ROOT/builds/system"; IMG="$OUTDIR/swordos-system-$VER.img"
DFS=/usr/sbin/debugfs; E2FSCK=/usr/sbin/e2fsck; RESIZE=/usr/sbin/resize2fs
LABEL="u:object_r:system_file:s0"

T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
mkdir -p "$OUTDIR"
log() { echo "[build] $*"; }
dfs() { "$DFS" -w -R "$1" "$IMG" >/dev/null 2>"$T/dfs.err" || { cat "$T/dfs.err"; exit 1; }; }
dfs_ro() { "$DFS" -R "$1" "$IMG" 2>/dev/null; }

log "verifying base"
echo "$BASE_SHA  $BASE" | sha256sum -c --quiet -
log "unpacking base"
xz -dc -T0 "$BASE" > "$IMG"

log "growing image and unsharing deduplicated blocks"
"$RESIZE" "$IMG" 2000M >/dev/null 2>&1
"$E2FSCK" -fy -E unshare_blocks "$IMG" >/dev/null 2>&1 || [[ $? -le 1 ]]

# ---- remove listed paths (recursive) ---------------------------------------
rm_tree() {   # $1 = absolute path inside image
  local p="$1" line name mode
  while IFS= read -r line; do
    name="$(cut -d/ -f6 <<<"$line")"; mode="$(cut -d/ -f3 <<<"$line")"
    [[ -z "$name" || "$name" == . || "$name" == .. ]] && continue
    if [[ "$mode" == 04* ]]; then rm_tree "$p/$name"; else dfs "rm $p/$name"; fi
  done < <(dfs_ro "ls -p $p")
  dfs "rmdir $p"
}
grep -vE '^\s*(#|$)' "$ROOT/android/gsi/remove.txt" | awk '{print $1}' | while read -r path; do
  if dfs_ro "stat $path" | grep -q "Inode:"; then log "remove $path"; rm_tree "$path"; else log "skip (absent) $path"; fi
done

# ---- add files with Android ownership/mode/SELinux label -------------------
printf '%s\0' "$LABEL" > "$T/label"
set_meta() {  # path mode
  dfs "set_inode_field $1 mode $2"; dfs "set_inode_field $1 uid 0"; dfs "set_inode_field $1 gid 0"
  dfs "ea_set -f $T/label $1 security.selinux"
}
add_dir()  { dfs "mkdir $1"; set_meta "$1" 040755; }
add_file() {  # local_src image_dst mode
  cp "$1" "$T/payload"; dfs "write $T/payload $2"; set_meta "$2" "$3"
}

LAUNCHER="$ROOT/builds/launcher/SwordLauncher.apk"
[[ -f "$LAUNCHER" ]] || "$ROOT/interface/launcher/build.sh"
log "add SwordLauncher"
add_dir /system/product/app/SwordLauncher
add_file "$LAUNCHER" /system/product/app/SwordLauncher/SwordLauncher.apk 0100644

log "append SwordOS properties"
dfs_ro "cat /system/product/etc/build.prop" > "$T/build.prop"
{ echo; echo "# --- SwordOS ---"; grep -vE '^\s*(#|$)' "$ROOT/android/props/swordos.prop"; } >> "$T/build.prop"
dfs "rm /system/product/etc/build.prop"
add_file "$T/build.prop" /system/product/etc/build.prop 0100644

# ---- finalise -------------------------------------------------------------
log "fsck + shrink to minimum + 64 MiB headroom"
"$E2FSCK" -fy "$IMG" >/dev/null 2>&1 || [[ $? -le 1 ]]
"$RESIZE" -M "$IMG" >/dev/null 2>&1
blocks=$(/usr/sbin/dumpe2fs -h "$IMG" 2>/dev/null | awk -F: '/^Block count/{gsub(/ /,"",$2);print $2}')
"$RESIZE" "$IMG" $(( blocks + 16384 )) >/dev/null 2>&1
"$E2FSCK" -fn "$IMG" >/dev/null 2>&1 && log "fsck clean"

ls -l "$IMG"
(cd "$OUTDIR" && sha256sum "$(basename "$IMG")" | tee "$(basename "$IMG").sha256")
