#!/data/data/com.termux/files/usr/bin/bash
# SwordOS Linux setup. Run inside Termux:
#     bash /system/product/etc/swordos/swordos-linux.sh [--no-debian]
#
# Gives two layers, both without root:
#   1. Termux native (fast, Bionic-based): bash, apt/pkg, git, python, clang,
#      openssh, make, cmake. Use this for everyday development.
#   2. Debian (armhf, glibc) in proot via proot-distro: the full Debian archive
#      for software that needs glibc or Debian packaging. Slower syscalls.
#
# Kernel limits on this device (verified from /proc/config.gz): no user or PID
# namespaces, so no Docker/LXC/podman. proot is the supported container model.
set -euo pipefail

WITH_DEBIAN=1
[[ "${1:-}" == "--no-debian" ]] && WITH_DEBIAN=0

say() { printf '\033[1;34m[swordos-linux]\033[0m %s\n' "$*"; }

if [[ -z "${PREFIX:-}" || "$PREFIX" != */com.termux/files/usr ]]; then
  echo "Run this inside the Termux app." >&2; exit 1
fi

say "Updating package lists"
pkg update -y

say "Installing the SwordOS developer toolset (Termux native)"
pkg install -y \
  bash-completion coreutils findutils grep sed gawk less nano vim \
  git openssh curl wget rsync tar xz-utils zip unzip \
  python clang make cmake pkg-config \
  procps htop iproute2 net-tools dnsutils termux-tools

# Shared storage (/sdcard) access needs the user to grant permission once.
if [[ ! -d "$HOME/storage" ]]; then
  say "Requesting access to shared storage (tap Allow on the phone)"
  termux-setup-storage || true
fi

if (( WITH_DEBIAN )); then
  say "Installing proot-distro"
  pkg install -y proot-distro
  if [[ -d "$PREFIX/var/lib/proot-distro/installed-rootfs/debian" ]]; then
    say "Debian already installed"
  else
    say "Installing Debian (armhf) into proot (downloads ~100-200 MB)"
    proot-distro install debian
  fi
  say "Installing base development packages inside Debian"
  proot-distro login debian -- bash -c '
    set -e
    export DEBIAN_FRONTEND=noninteractive
    apt-get update
    apt-get install -y --no-install-recommends \
      build-essential git python3 python3-pip python3-venv \
      openssh-client curl ca-certificates nano less procps
    apt-get clean
  '
fi

# Convenience commands.
mkdir -p "$PREFIX/bin"
cat > "$PREFIX/bin/debian" <<'EOF'
#!/data/data/com.termux/files/usr/bin/bash
exec proot-distro login debian --shared-tmp "$@"
EOF
chmod 0755 "$PREFIX/bin/debian"

say "Done."
say "  Termux shell: you're in it (pkg install <name> for more tools)"
(( WITH_DEBIAN )) && say "  Debian shell: type  debian"
