#!/data/data/com.termux/files/usr/bin/bash
# SwordOS Linux setup. Run inside Termux:
#     bash /system/product/etc/swordos/swordos-linux.sh
#
# Installs the SwordOS developer toolset in Termux (native, no root, no proot):
# bash, pkg/apt, git, python, clang, make/cmake, openssh and common utilities.
# (Debian/proot and chroot were dropped from SwordOS by owner decision, 2026-12-13.)
#
# Kernel limits on this device (verified from /proc/config.gz): no user or PID
# namespaces, so no Docker/LXC/podman.
set -euo pipefail

say() { printf '\033[1;34m[swordos-linux]\033[0m %s\n' "$*"; }

if [[ -z "${PREFIX:-}" || "$PREFIX" != */com.termux/files/usr ]]; then
  echo "Run this inside the Termux app." >&2; exit 1
fi

say "Updating package lists"
pkg update -y

say "Installing the SwordOS developer toolset"
pkg install -y \
  bash-completion coreutils findutils grep sed gawk less nano vim \
  git openssh curl wget rsync tar xz-utils zip unzip \
  python clang make cmake pkg-config \
  procps htop iproute2 net-tools dnsutils termux-tools

# Shared storage (/sdcard) access needs the user to grant permission once.
if [[ ! -d "$HOME/storage/shared" ]]; then
  say "Requesting access to shared storage (tap Allow on the phone)"
  termux-setup-storage || say "Shared storage setup failed. Run termux-setup-storage to retry."
fi

say "Done. You're in the SwordOS Linux shell (Termux). Use 'pkg install <name>' for more tools."
