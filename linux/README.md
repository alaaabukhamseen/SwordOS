# SwordOS Linux layer

| Layer | What | Root? | Status |
|---|---|---|---|
| Termux native | bash, pkg/apt, git, python, clang, make/cmake, openssh (Bionic libc) | no | shipped in image 0.2.0 |
| Debian armhf | full Debian archive via `proot-distro` (glibc), command `debian` | no | installed by `swordos-linux.sh` |
| chroot Debian | near-native speed, needs root (`userdebug` base allows `adb root`) | yes | planned |
| Docker / LXC | **not possible**: the kernel has no USER_NS / PID_NS / IPC_NS | n/a | n/a |

**Termux:**
- **Source:** F-Droid build `com.termux_1002.apk` (0.118.3), multi-ABI, signed by the F-Droid key.
  - GPG signature verified against F-Droid repo key `37D2C98789D8311948394E3E41E7044E1DBA2E89` (`prebuilt/com.termux_1002.apk.asc`).
  - SHA-256 `e6265a57eb5ca363808488e3b01955958bed93bc0c8a0d281849b363b11027ec` (pinned in `scripts/build/build_system.sh`).
- **Why not the GitHub build:** it's signed with Termux's *public* test key. Per Termux's own README, anyone can forge an update that installs over it.
- **Updates:** come from F-Droid (same signing key).

**Setup** (on the phone, inside Termux): `bash /system/product/etc/swordos/swordos-linux.sh`

**Not yet verified on the device:**
- the proot-distro v5 rootfs path used for the "already installed" check
- the Termux package names on the `arm` repository
