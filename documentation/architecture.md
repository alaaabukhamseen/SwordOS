# SwordOS architecture (v1) — decision record

- Status: **accepted for development**, 2026-12-13.
- Install: **blocked until the bootloader is officially unlocked**, expected around 2026-12-26 after Transsion's 14-day account wait.

## 1. Constraints that decide the design (all verified on the device)
| Constraint | Consequence |
|---|---|
| 32-bit ARM kernel and userspace, 64-bit binder ABI | Only **`arm32_binder64`** system images can boot |
| Vendor = Android 13 (VNDK 33), Treble, virtual A/B, dynamic partitions (`super`) | A **GSI** in `system` keeps the stock vendor: modem, IMS, camera, Wi-Fi/BT, GNSS, sensors, PowerVR GPU |
| No Unisoc kernel or vendor source; no USER_NS/PID_NS | **Stock kernel and vendor stay.** Linux = proot (unrooted) or chroot (rooted) |
| 15 GiB host RAM, NTFS project drive | **A full AOSP source build is impractical on this host.** SwordOS is assembled by modifying a prebuilt, source-published GSI |
| 2 GB RAM, eMMC, GE8322 GPU, 60 Hz | Low-RAM tuning, no live blur, minimal resident services |

## 2. Base: TrebleDroid AOSP 15 `arm32_binder64` vanilla
- **Image:** `system-td-arm32_binder64-ab-vanilla.img.xz`, release `ci-20250415`, based on `android-15.0.0_r26`.
- **Source:** https://github.com/TrebleDroid/treble_experimentations/releases/tag/ci-20250415. Sources and patches are published (`manifest.xml`, `patches-for-developers.zip`).
- **Why this one:**
  - It's the upstream most community GSIs build on.
  - It's plain AOSP with nothing extra.
  - It's the last Android 15 release.
  - The Android 16 release (`ci-20250617`) is marked by its maintainer as "just be happy if it boots".
- **Rejected:**
  - **VoltageOS 4.5 a64:** a heavier ROM skin, and it changes more than we need.
  - **LineageOS and crDroid:** no a64 builds published.
  - **Android 16 TrebleDroid:** too early.
- **Known risks:**
  1. **Security patch level.** It's older than the stock 2026-10 build, so SwordOS trades patch recency for control. Tracked.
  2. **TrebleDroid issues.** Some devices lose mobile data or IMS, and fixes come through TrebleDroid's "Treble app" settings. Verify on the device.
  3. **Google Play on a64.** Community reports say GApps on arm32_binder64 is unreliable. **Play Store support is unproven until it's demonstrated on this phone.**
  4. **System partition size.** The GSI is larger than stock `system` (510 M). The logical partitions in `super` must be resized with `fastboot` (`delete-logical-partition product_a` + `resize-logical-partition system_a`). This is part of the install plan and needs your approval.

## 3. What SwordOS adds (the "SwordOS layer")
Assembled by `scripts/build/` into a new `system.img`. Everything is source-controlled in this repository.

| Component | Implementation | Directory |
|---|---|---|
| **Launcher** | Native Java app (no Gradle, aapt2/d8 build), minimal, Liquid-Glass-inspired static surfaces. Installed as a priv-app and the default HOME | `interface/launcher/` |
| **System look** | Runtime resource overlays (RRO) for framework and SystemUI: colours, radii, fonts, quick-settings layout, animation scales | `interface/overlays/` |
| **Settings additions** | A SwordOS settings app (performance profile, Linux environment, debloat state) | `interface/settings/` |
| **Linux** | Bundled armhf Debian/Alpine userspace plus a launcher-integrated terminal: proot without root, chroot with root | `linux/` |
| **Performance** | `ro.config.low_ram=true`, tuned lmkd and zRAM props, dex2oat profiles, fewer default services | `android/props/` |
| **Debloat** | The base GSI is already vanilla. The SwordOS layer removes the remaining unneeded AOSP apps from the image | `android/debloat/` |
| **Google services** | Phase 2. Test whether GApps (or microG) works on this phone first; only then integrate | `android/gms/` |

## 4. Install procedure (prepared, NOT executed; needs your approval)
1. Officially unlock the bootloader (wipes data, so back up your data first).
2. **Back up** every stock partition readable over fastboot/ADB, plus the stock firmware package for `261110V1375` verified before any flash.
3. `fastboot flash vbmeta` with verification disabled (`--disable-verity --disable-verification`), using the stock vbmeta.
4. Resize the logical partitions, then `fastboot flash system swordos-system.img`.
5. Wipe data and boot. Then go through the hardware test checklist: calls, SMS, data, Wi-Fi, BT, camera, audio, GPS, sensors, charging.
6. **Recovery:** flash the stock firmware with the Unisoc download tool (PAC), or reflash the backed-up partitions.

## 5. Build pipeline (this host, no root)
```
firmware/base/*.img.xz  -> xz -d -> raw ext4 system.img
                         -> debugfs/e2fsck/resize2fs: remove apps, add SwordOS APKs, overlays, props
                         -> e2fsck -f, then size-check against the super layout
                         -> builds/swordos-system-<version>.img + SHA256SUMS
```
Every build is reproducible from `scripts/build/build_system.sh` and the pinned base SHA-256.
