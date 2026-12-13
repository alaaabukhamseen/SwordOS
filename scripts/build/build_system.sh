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
OUTDIR="${SWORD_SYSTEM_OUTDIR:-$ROOT/builds/system}"
NAME="swordos-system-$VER.img"
DFS=/usr/sbin/debugfs; E2FSCK=/usr/sbin/e2fsck; RESIZE=/usr/sbin/resize2fs
LABEL="u:object_r:system_file:s0"

mkdir -p "$OUTDIR"
exec 9<"$OUTDIR"
flock -n 9 || { echo "Another system build is running" >&2; exit 1; }
STAGE="$(mktemp -d "$OUTDIR/.build.XXXXXXXX")"
T="$(mktemp -d)"
trap 'rm -rf "$T" "$STAGE"' EXIT
IMG="$STAGE/$NAME"
log() { echo "[build] $*"; }
# debugfs can report command failures on stderr while returning success.
checked_dfs() {
  local status=0
  LC_ALL=C "$DFS" "$@" "$IMG" 2>"$T/dfs.err" || status=$?
  if (( status )) || grep -qv '^debugfs [0-9]' "$T/dfs.err"; then
    cat "$T/dfs.err" >&2
    return 1
  fi
}
dfs() { checked_dfs -w -R "$1" >/dev/null; }
dfs_ro() { "$DFS" -R "$1" "$IMG" 2>/dev/null; }
# exists PATH -> 0 if the path exists in the image (no `| grep -q` under pipefail)
exists() { local o; o="$(dfs_ro "stat $1")"; [[ "$o" == *"Inode:"* ]]; }

log "verifying base"
echo "$BASE_SHA  $BASE" | sha256sum -c --quiet -
log "unpacking base"
xz -dc -T0 "$BASE" > "$IMG"

log "growing image and unsharing deduplicated blocks"
"$RESIZE" "$IMG" 2000M >/dev/null 2>&1
"$E2FSCK" -fy -E unshare_blocks "$IMG" >/dev/null 2>&1 || [[ $? -le 1 ]]

# ---- remove listed paths (recursive) ---------------------------------------
rm_tree() {   # $1 = absolute path inside image
  local p="$1" name mode inode uid gid size rest listing
  listing="$(checked_dfs -R "ls -p $p")"
  while IFS=/ read -r rest inode mode uid gid name size rest; do
    [[ -z "$name" || "$name" == . || "$name" == .. ]] && continue
    if [[ "$mode" == 04* ]]; then rm_tree "$p/$name"; else dfs "rm $p/$name"; fi
  done <<< "$listing"
  dfs "rmdir $p"
}
awk 'NF && $1 !~ /^#/ {print $1}' "$ROOT/android/gsi/remove.txt" | while read -r path; do
  if exists "$path"; then log "remove $path"; rm_tree "$path"; else log "skip (absent) $path"; fi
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
bash "$ROOT/interface/launcher/build.sh"
log "add SwordLauncher"
add_dir /system/product/app/SwordLauncher
add_file "$LAUNCHER" /system/product/app/SwordLauncher/SwordLauncher.apk 0100644

# ---- Linux layer: Termux (F-Droid build, GPG-verified) + SwordOS setup ----
TERMUX="$ROOT/linux/prebuilt/com.termux_1002.apk"
TERMUX_SHA=e6265a57eb5ca363808488e3b01955958bed93bc0c8a0d281849b363b11027ec
echo "$TERMUX_SHA  $TERMUX" | sha256sum -c --quiet -
log "add Termux 0.118.3 (system app, armeabi-v7a libs in lib/arm)"
add_dir /system/product/app/Termux
add_file "$TERMUX" /system/product/app/Termux/Termux.apk 0100644
add_dir /system/product/app/Termux/lib
add_dir /system/product/app/Termux/lib/arm
mkdir -p "$T/termuxlib"
unzip -q -j -o "$TERMUX" 'lib/armeabi-v7a/*.so' -d "$T/termuxlib"
for so in "$T"/termuxlib/*.so; do
  add_file "$so" "/system/product/app/Termux/lib/arm/$(basename "$so")" 0100644
done
log "add SwordOS Linux setup script"
exists /system/product/etc/swordos || add_dir /system/product/etc/swordos
add_file "$ROOT/linux/swordos-linux.sh" /system/product/etc/swordos/swordos-linux.sh 0100644

log "append SwordOS properties"
checked_dfs -R "cat /system/product/etc/build.prop" > "$T/build.prop"
{ echo; echo "# --- SwordOS ---"; grep -vE '^\s*(#|$)' "$ROOT/android/props/swordos.prop"; } >> "$T/build.prop"
dfs "rm /system/product/etc/build.prop"
add_file "$T/build.prop" /system/product/etc/build.prop 0100644

# ---- finalise -------------------------------------------------------------
log "fsck + shrink to minimum + 64 MiB headroom"
"$E2FSCK" -fy "$IMG" >/dev/null 2>&1 || [[ $? -le 1 ]]
"$RESIZE" -M "$IMG" >/dev/null 2>&1
blocks=$(/usr/sbin/dumpe2fs -h "$IMG" 2>/dev/null | awk -F: '/^Block count/{gsub(/ /,"",$2);print $2}')
"$RESIZE" "$IMG" $(( blocks + 16384 )) >/dev/null 2>&1
"$E2FSCK" -fn "$IMG" >"$T/final-check" 2>&1 || { cat "$T/final-check" >&2; exit 1; }
log "fsck clean"

(cd "$STAGE" && sha256sum "$NAME" | tee "$NAME.sha256")
mv -f "$IMG" "$OUTDIR/$NAME"
mv -f "$STAGE/$NAME.sha256" "$OUTDIR/$NAME.sha256"
