# SwordOS — Technical Research Log

Status markers: **[VERIFIED]** observed directly · **[SOURCED]** from a cited external source, not yet confirmed on device · **[ASSUMPTION]** unconfirmed · **[OPEN]** unknown.

---

## 2026-12-12 — Session 1: Phase 1 start (host + connection)

### Host environment [VERIFIED]
| Item | Value |
|---|---|
| OS | Ubuntu 24.04.5 LTS, kernel 6.14.0-27, x86_64 |
| CPU / RAM | 8 threads / 15 GiB RAM + 4 GiB swap |
| Home disk (`/`) | 233 G, **97 % full (8.7 G free)**. Do not put builds here. |
| Project drive | `/media/mohd-hp/3lawi hard disk` = `/dev/sdb`, **ntfs3**, 425 G free |
| sudo | Needs a password (I can't use it non-interactively) |
| Present | git 2.43, Python 3.12.3, OpenJDK 17.0.21, gcc 13.3, make 4.3 |
| Missing | adb, fastboot, gradle, clang, cmake, repo, lz4, simg2img, lpunpack, 7z, Android SDK |
| USB access | User is in `plugdev`; the phone's USB node is `root:plugdev rw`, so no udev rule is needed for the current device ID |

### Phone on USB [VERIFIED]
- `lsusb`: `1782:4001 Spreadtrum Communications Inc. itel A50C`, iSerial `140777053N001724`.
- Only interface exposed: class 6 / PTP-MTP. **No ADB interface (class ff/42/01) is present, so USB debugging is off.**

### Constraints this already establishes
1. **NTFS is unsuitable for AOSP/kernel builds.** The tree needs POSIX permissions, executable bits, many symlinks, and case-sensitive behaviour that ntfs3 with a fixed `uid=1000` mount does not reliably preserve. Android's build docs expect ext4 or a similar Linux filesystem. If we build a full ROM or kernel, we will need an ext4 partition or image (for example a loop-mounted ext4 image on this drive). Small components (APKs, scripts) are fine on NTFS.
2. **15 GiB of host RAM is below AOSP's recommended minimum.** Google's requirements page asks for ≥ 64 GB RAM for a full AOSP build [SOURCED: source.android.com/docs/setup/start/requirements, to re-check]. A full ROM build on this host would need heavy swap and low `-j` and would take a very long time. That already counts against "build AOSP from scratch" in Phase 2, and in favour of GSI- or stock-based approaches plus independently built components.
3. No sudo means user-level installs only (`~/.local`, or the project's `tools/`), unless you run apt yourself.

### Action items
- [ ] You: enable Developer options and USB debugging on the phone, then accept the RSA prompt.
- [ ] Install ADB/fastboot (by you with apt, or by me as a user-level Google platform-tools install).
- [ ] Run `scripts/recon/device_recon.sh` (read-only) and write `documentation/device-report.md` from its output.
