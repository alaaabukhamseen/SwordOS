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

## 2026-12-12 — Session 1 (cont.): ADB connected, recon complete

- You installed `adb`/`fastboot` 34.0.4 (Ubuntu package) and authorised the host. Device: `140777053N001724`, product `A669L-OP-F1`.
- Ran `scripts/recon/device_recon.sh`: 56 read-only captures, now in `device/recon/20261212-223004-140777053N001724/`. Saved the kernel config to `kernel/stock-5.15.180-config`.
- Full findings: `documentation/device-report.md`.

### Key decisions this forces (input to Phase 2)
1. **The system is fully 32-bit** (armv7l kernel, armeabi-v7a userspace, zygote32). The platform is SC9863A (`sp9863a`), marketed as T603. **The Linux userspace must be armhf.** arm64 ROMs and GSIs are excluded; only `arm32_binder64` GSIs are candidates.
2. **No USER_NS/PID_NS/IPC_NS/SYSVIPC.** Linux integration is limited to proot (no root) or chroot (root). Docker and LXC are impossible on the stock kernel.
3. **The bootloader is locked; AVB is green; OEM unlock is not allowed** in its current state. Every system-level change (debloat via partition edits, custom SystemUI, chroot Linux) depends on unlocking first. Without an unlock, SwordOS is limited to userspace: a launcher, `pm disable-user`/uninstall for user 0 via ADB, and proot Linux.
4. **Storage is eMMC; the display is 60 Hz; the GPU is GE8322.** The UI budget must be conservative: no real-time blur and minimal overdraw.
5. **No kernel source has been found.** A custom kernel is not feasible right now.

## 2026-12-12 — OEM unlock state

- **[V]** The "OEM unlocking" switch in Developer options is **greyed out** (you checked on the device).
- **[V]** `sys.oem_unlock_allowed=0`. Services present: AOSP `oem_lock`, `persistent_data_block` (on `persist`, 2 MiB), and a **Transsion-specific `oem_unlock_data` service** (`com.transsion.service.oemunlockdata.IOemUnlockDataService`). The props `ro.os_oem_unlock_data_support=1`, `ro.os_oemunlock_abnormal=1` and `ro.os_oemunlock_install_verify=1` are set.
- **[V]** This is not a financed or locked device: `com.google.android.devicelockcontroller` is installed but disabled (`enabled=2`), there are no device admins, and there is no device owner.
- **Interpretation [ASSUMPTION, to verify]:** Transsion gates OEM unlocking behind its own `oem_unlock_data` authorisation, which ordinary users cannot get. The AOSP switch stays greyed until that service permits it. No official itel unlock programme is known.
- **Consequence:** there is no official unlock path. The only known route is the unofficial BootROM method (CVE-2022-38694), which is unverified for the A669L, high risk, and needs a verified full firmware backup plus your explicit approval.
- **Path forward:** SwordOS v1 is designed as a **non-destructive userspace layer on the locked stock system** (works with the bootloader locked, keeps Play certification and OTA updates):
  - custom launcher/home app
  - ADB-applied, reversible debloat profiles
  - an armhf proot Linux environment
  - measured tuning within user/ADB permissions

  The system-level ROM track stays in research until an unlock and a recovery plan are verified.

### Correction (same session)
- **[V, from you]** The OEM unlocking switch **can be toggled**. The earlier "greyed out" report was wrong or has since changed. It is still **off** (`sys.oem_unlock_allowed=0`).
- So the Transsion `oem_unlock_data` gate does not block the switch on this unit. The earlier "no official path" conclusion is withdrawn.
- **[OPEN]** Whether bootloader-mode `fastboot flashing unlock` works, or whether Unisoc/Transsion requires a signed unlock token (Unisoc devices often use `fastboot oem get_identifier_token` plus a vendor-signed `unlock_bootloader` blob). This must be tested in fastboot mode before any plan relies on unlocking.

### OEM unlock toggle → "Network connection failed"
- **[V, from you]** Turning the switch on and confirming the PIN gives the error "network connection failed".
- **[V]** logcat (system_server, `OemLock`): right after the PIN confirmation, the unlock bit is written back as false ("Update OEM Unlock bit in pst partition to false", 4 attempts). The Transsion online authorisation step that fails is not logged under an obvious tag.
- **[V] Likely root cause: the phone's clock is wrong.** The phone reads `Fri Mar 20 2026 09:34 UTC`; the real date is `Sat Dec 12 2026`. That is about 9 months behind, and it equals the firmware build date (the clock was reset to the build time). Automatic time is on (`auto_time=1`) but hasn't corrected it. Android reports the Wi-Fi as `PARTIAL_CONNECTIVITY` even though ICMP works (ping 8.8.8.8 is OK). With a clock in the past, TLS certificates issued after March 2026 look "not yet valid", so HTTPS fails. This would explain both the validation failure and the failed Transsion unlock check. [ASSUMPTION: consistent with all observations, not yet proven]
- Fix: set the date and time correctly (manually if automatic time doesn't sync), check that Wi-Fi loses the "limited connection" state, then retry.

### After the clock fix
- **[V]** The phone clock is now correct (Sat Dec 12 2026, +03). Wi-Fi is VALIDATED, with no more partial connectivity. **This confirms the clock was the cause of the "network connection failed" error.**
- **[V, from you]** The unlock attempt now reaches Transsion's server, which **refuses because the account was registered less than 2 weeks ago**. logcat shows `OemLock` reverting the bit to false again.
- This is a **server-side anti-theft waiting period**, an access control. It must not be bypassed, and per the project rules we won't. Changing the phone's date cannot affect a server-side check.
- **Plan:** retry OEM unlocking about 14 days after the account registration (around 2026-12-26 or later, depending on when the account was registered). Keep the phone signed in and online. Meanwhile, continue the userspace work and prepare the firmware backup and recovery plan.

## 2026-12-12 — Toolchain + benchmark harness

- **Android SDK (minimal)** in `tools/android-sdk`. Not committed; reproduce with `scripts/setup/install_sdk.sh`. Contents: build-tools 36.0.0 (aapt2 2.20, d8 8.10.9), platform android-36, platform-tools 37.0.3. All archives were verified against the SHA-1s in Google's `repository2-3.xml`. **No Gradle:** apps will be built with aapt2 + javac + d8 + apksigner to keep builds small and reproducible on a 15 GiB host.
- **Benchmark harness:** `benchmarks/run_baseline.sh <label>` plus `benchmarks/summarize.py` (compare two runs with `summarize.py A B`). It measures:
  - boot (wall clock plus `boot_progress_*` events)
  - idle RAM/CPU after 180 s on the home screen
  - process-cold launch of 7 apps × 5 runs
  - Settings scroll jank (gfxinfo)
  - sequential eMMC write/read

  Side effects, all reverted: one normal reboot, the stay-awake setting (restored afterwards), and temp files in `/data/local/tmp`.
- **Method limits [documented]:**
  - Without root there is no `drop_caches` and toybox `dd` has no O_DIRECT, so the read test evicts the page cache by writing a 1.5 GB file. Launches are process-cold, not page-cache-cold.
  - The idle measurement is taken with the screen on: with a secure lock, turning the screen off would need you to unlock again.
- **Verified:** a launch while the keyguard is showing returns no `TotalTime`, so the harness waits until `isKeyguardShowing=false` and the phone reports Awake.
- **Blocked:** battery at 17 %, and charging from the laptop USB port barely keeps up. The baseline needs ≥ 80 %.

## 2026-12-13 — Stock baseline captured

- Results: `documentation/baseline-stock.md`. Headline numbers: boot 52.6 s, idle MemAvailable 990 MB, median launch 831 ms, scroll jank 0.6 %, eMMC 205 MB/s write and 170 MB/s read.
- Fixed a harness bug: `| grep -q` under `pipefail` gave false negatives (SIGPIPE upstream), so the run hung at the unlock wait. I restarted it with `--no-reboot` and merged in the boot data. Because of that, idle was measured at about 14 minutes uptime.

## 2026-12-13 — Debloat review list (proposal only)

- Inventoried all 275 system packages, read-only (`android/debloat/collect.sh` + `inventory.py`). Pulled 84 APKs one at a time for labels and permissions; 20 vendor/odm APKs are not pullable without root, and all of those are kept.
- **[V] Default role holders:** dialer = `com.sh.smart.caller` (labelled "Phone"), SMS = Google Messages, home = itel launcher, browser = Chrome, emergency = Safety Hub, gallery = Photos Go. These are added to the tool's protected list.
- Wrote `documentation/debloat-review.md` and three profiles: tier 1 (8 packages, recommended), tier 2 (9, one at a time), tier 3 (optional, all commented out).
- Wrote `debloat.sh` (plan/apply/restore, state file, protected list). Its `plan` output was verified on the device for tiers 1 and 2, and protected packages were confirmed to be refused. **Nothing has been applied.**

## 2026-12-13 — OTA, drive incident, Tier 1 applied

- **[V] OTA applied during a benchmark reboot.** The build went from 260320V1338 to **261110V1375** (system patch 2026-10-05, vendor 2026-07-05, kernel 5.15.197). The active slot is now `_a`; the phone is still locked and green. The update had been staged in the background by itel's updater. The kernel config is unchanged apart from `CONFIG_BLOCK_LEGACY_AUTOLOAD`. After that I ran `cmd package bg-dexopt-job` (8 min) so the measurements would be stable.
- **[V] The external WD drive dropped off USB at 14:53:33,** 1 s after the phone. Lost writes left 3 damaged MFT records (`r=4a822..4a824`) in `benchmarks/results/stock-261110V1375-20261213-145139/`, and the NTFS volume is dirty. `git fsck` is clean. **Pending:** chkdsk or ntfsfix by you.
- **[V] Tier 1 applied** (8 packages, state file `backups/debloat/state-20261213-151821.tsv` + `-153413.tsv`). Result: idle "Used RAM" −92 MB and swap −94 MB; no measurable change in boot or launch. See `documentation/tier1-results.md`.
- **[V] PackageManager persists state lazily.** An `adb reboot` 8 s after `pm disable-user` lost the change, so the tool now waits and verifies.

## 2026-12-13 — SwordOS build track started

- **Base chosen:** TrebleDroid `ci-20250415`, `system-td-arm32_binder64-ab-vanilla.img.xz` (android-15.0.0_r26), SHA-256 `9363ef43…8a1e` (computed locally; the release publishes no digest). See `documentation/architecture.md`.
  - Contents: raw ext4, 1.47 GB, `shared_blocks`.
  - Build: `treble_a64_bvS-userdebug`, test-keys.
  - **Security patch 2025-03-05.** That's about 19 months older than stock 261110V1375 (2026-10-05), a known cost of this base.
- **Build pipeline without root works:** `resize2fs` then `e2fsck -E unshare_blocks` removes `shared_blocks`, and `debugfs` edits the image (rm/mkdir/write/set_inode_field/ea_set).
- **`scripts/build/build_system.sh` produces `builds/system/swordos-system-0.1.0.img`** (1.46 GB, fsck clean, SHA-256 `54183f4f…5f3e`), built in 40 s. Verified inside the image:
  - 10 apps from `android/gsi/remove.txt` are gone.
  - SwordLauncher is in `/system/product/app` with uid 0, mode 0644 and label `u:object_r:system_file:s0`, byte-identical to the built APK.
  - SwordOS props were appended.
- **SwordLauncher 0.1.0** (`interface/launcher`, 25 KB) builds with aapt2/javac/d8/apksigner. Signed with a dev key in `builds/keys/`; the key isn't committed.
- **Not yet tested on any device.** Installing on the phone needs the official unlock (around 2026-12-26) and your approval.

## 2026-12-13 — SwordLauncher tested on the phone (stock 261110V1375, as a normal app)

- Installed `os.sword.launcher` 0.1.0 with `adb install`, then updated to 0.1.1. Removable with `adb uninstall os.sword.launcher` or from Settings.
- **[V]** Runs with no crashes (crash buffer empty). Process-cold start: 659–913 ms (3 runs).
- **[V]** Memory in the foreground once settled: about 33–40 MB PSS (native heap 18 MB, mostly icon bitmaps; Java heap 4 MB). Startup peak was 132 MB. For reference, the itel launcher showed 149 MB PSS, 115 MB of it swapped out while in the background, so this is not a like-for-like comparison. To be measured with `run_baseline.sh` once SwordOS is set as home.
- **[V] 0.1.1 fix:** white labels were unreadable on a light wallpaper. Added a dark tint to the glass and a static text shadow, which adds no per-frame cost.

## 2026-12-13 — SwordOS 0.2.0: Linux layer

- **[V] Memory props.**
  - `dalvik.vm.heap*` are set by vendor `/vendor/etc/init/init.md.rc` (by DDR size), so they survive a GSI.
  - `ro.config.low_ram` and `ro.lmk.*` come from the stock system image and **will not** carry over. Stock values are saved in `android/props/stock-memory-props.txt`. They'll be applied only after testing on the device, because Go mode on a full AOSP image changes behaviour.
- **[V] Termux:**
  - Version 0.118.3 is the stable release and supports armeabi-v7a.
  - The GitHub builds are signed with a public test key, so they're rejected.
  - **The F-Droid build is used instead,** with its GPG signature verified (good signature, F-Droid key `37D2…2E89`).
  - proot-distro v5.11.0 (Dec 2026) maps armv7l to `arm`.
- **[V] Image `swordos-system-0.2.0.img`** (1.60 GB, fsck clean, SHA-256 `68172a54…480f`), verified inside:
  - Termux is in `/system/product/app/Termux`, byte-identical to the verified APK, with its armeabi-v7a libs in `lib/arm/`.
  - `/system/product/etc/swordos/swordos-linux.sh` is present.
  - Everything is labelled `system_file`, root-owned, mode 0644.
- Untested on the device (blocked by the bootloader).

## 2026-12-13 — SwordLauncher 0.2.0: home screen, folders, dock, swipe-up drawer

- **Your request:** a normal home screen with folders, and swipe up for Recent and All apps; all apps should not always be shown.
- **Implemented:**
  - Home: clock/date, up to 4×5 user-placed apps and folders, reorderable with Move left/right.
  - Dock: up to 5 apps, seeded on first run with the default dialer, SMS, camera and browser.
  - Folders: named, 2×2 preview icon, open as a glass panel.
  - Swipe-up drawer: search, **Recent** and **All apps** A–Z. Recent uses UsageStats once you grant Usage access, and falls back to SwordOS's own launch history.
  - Long-press menus everywhere.
  - Model saved as JSON in SharedPreferences.
- **[V] On the phone** (stock build, as a normal app):
  - Swipe up opens the drawer, Back closes it, and the grid scrolls.
  - Long-press → Add to home and → Add to folder → New folder ("Google") both work. Adding a second app to the folder works, the home screen shows the folder preview, and tapping opens the folder panel.
  - Crash buffer empty throughout. PSS 34.5 MB after the session.
- **Limitation:** the live task switcher (recent tasks with previews) is system UI. It's provided by the default launcher's QuickStep, and a normal app can't supply it. To be addressed once SwordOS owns the system image.
- Rebuilt `swordos-system-0.2.0.img` with launcher 0.2.0.

## 2026-12-13 — Feature roadmap agreed; launcher 0.3.0 (batch 1)

- You chose all 60 proposed features except the Debian ones (#41, #45). Roadmap: `documentation/feature-roadmap.md`. Debian removed from `linux/swordos-linux.sh`.
- **Launcher 0.3.0 (67 KB) adds:**
  - theme system (auto/dark/light via theme attrs, 6 accent colours)
  - SwordOS settings screen
  - grid 4/5 columns and S/M/L icons
  - hide and rename apps
  - Hijri (Umm al-Qura) date
  - swipe down for notifications (StatusBarManager via reflection, EXPAND_STATUS_BAR)
  - A–Z fast scroll (SectionIndexer)
  - "Most used" (UsageStats, 7 days)
  - Linux and Settings chips in the drawer
  - JSON backup/restore through the Storage Access Framework
  - Arabic strings and RTL
- **[V] On the phone:**
  - Auto theme picked light (system is in light mode).
  - Hijri shows "4 Rajab 1448".
  - Recent and Most used are populated (you had granted Usage access).
  - The settings screen renders.
  - Swipe down opens the shade.
  - Rename Clock→Alarm→Clock re-sorts correctly.
  - The fast-scroll bar shows.
  - No crashes; PSS 28.7 MB.
- **Built but not yet exercised on the device:** column/icon-size changes, hide/unhide, backup/restore, Arabic UI.

## 2026-12-13 — Launcher 0.4.0 (batch 2)

- **Model v2:** pages (max 5), folder colour, widget ids. v1 layouts migrate automatically ([V] your layout survived).
- **Added:**
  - View drag-and-drop: reorder, app-on-app makes a folder, drop onto a folder, home↔dock, drag to the screen edge flips page or creates one
  - pages with dots and horizontal swipe
  - folder colours
  - icon packs (ADW/Nova `appfilter.xml`)
  - notification dots (NotificationListenerService)
  - AppWidgetHost widgets on page 1 (max 3)
  - gestures: double-tap and two-finger up/down → flashlight, camera, search, notifications, quick settings, SwordOS settings
  - drawer category chips (ApplicationInfo.category)
  - universal search: BigDecimal calculator, 20 Settings pages with EN/AR keywords, contacts with runtime permission
  - app shortcuts in long-press menus (LauncherApps.getShortcuts, only when SwordOS is the default home)
- **[V] On the phone:**
  - drag reorder works
  - Chrome dropped from the dock onto Settings made "Folder", and Chrome left the dock
  - folder colour works (mint)
  - the empty-space menu works
  - Add page now works (bug found and fixed: refreshHome was deleting the new empty page)
  - page dots show
  - category chip "Games" filters to 4 apps
  - `12*3+4` gives "= 40"; "wifi" finds the Wi-Fi settings page
  - double-tap opens search with the keyboard
  - no crashes
- **PSS 51 MB** with the settings screen open in the same process (was 29 MB). To be checked in a clean benchmark.
- **Still needs one of your actions:**
  - widgets: the system Allow dialog
  - badges: Notification access
  - shortcuts: SwordOS set as the default home
  - icon packs: install a pack

## 2026-12-26 — Local copy lost and recovered; unlock preparation

- **[V] The 3lawi drive was reformatted (btrfs, created 2026-12-21).** The local project, the SDK, the built images, the debloat undo files and the old launcher signing key are gone. GitHub had everything up to `a84ae3f` (2026-12-13).
- **[V]** The unpushed work (launcher performance fixes, recents gestures, `launcher_perf.sh`) was rebuilt by replaying the source edits from the old session log on a fresh clone. It compiles, and its `classes.dex`, manifest, resources and home layout are byte-identical to the build installed on the phone (tested 2026-12-13). The `benchmarks/results/launcher-*` raw results were not recovered.
- **New signing key:** builds from today can't update the launcher already on the phone. It must be uninstalled first, which loses its settings.
- **Debloat undo:** the state files are lost. Tier 1 disabled these 8 packages; undo with `pm enable`: com.transsnet.store, com.transsion.plat.appupdate, com.idea.questionnaire, com.facebook.appmanager, com.facebook.services, com.facebook.system, com.talpa.hibrowser, android.autoinstalls.config.transsion.device.
- **[O] Stock firmware for `261110V1375` was not found.** Third-party mirrors only, with older builds and no checksums. The full-flash recovery path is therefore not available yet.
- **[PROPOSED] First boot through DSU** (Dynamic System Updates) instead of flashing: the image goes beside the stock system, which is not overwritten. Google documents that GSIs need an unlocked bootloader. Not verified on the A669L.
- **[O]** Whether this bootloader accepts `fastboot flashing unlock`, or wants a Unisoc identifier token, is still unknown.
- **[V]** `swordos-system-0.2.0.img` was rebuilt from the pinned base (1.6 GB, sha256 `64ad02c4…1e5b`, fsck clean). It has never been booted on hardware.
- **[V, from you]** itel's server still refuses OEM unlocking (account under 2 weeks old). Retry from 2026-12-27. The phone's clock was a day ahead with automatic time off.
- **[V]** `gsi_tool` and `com.android.dynsystem` are present on the phone, so DSU looks possible after an unlock.

## 2026-12-27 — OEM unlocking on; bootloader queried (read-only)

- **[V]** `sys.oem_unlock_allowed=1`. The bootloader is still locked and AVB is green.
- **[V]** Bootloader fastboot works on this host. `flashing get_unlock_ability` answers `Not implement.` and `oem device-info` answers `unknown cmd.`; most getvars are blank. Current slot `a`, 2 slots, max download 128 MiB.
- **[O]** So it is still unknown whether `fastboot flashing unlock` works. Only trying it can tell.
- **[PLAN]** Keep itelOS and run SwordOS beside it through DSU. There is no power-on menu: normal power-on starts itelOS.
- You approved the unlock, on condition of a backup, known passwords, at least 60 % battery and automatic date. The battery was at 20 % and the date was wrong, so it was held.
- **[V] Unlock tried once, refused.** At 72 % battery, after you said nothing on the phone needed saving, `fastboot flashing unlock` answered `FAILED (remote: 'unknown cmd.')`.
- **[V]** Afterwards itelOS booted normally: still locked, AVB green, slot `a`, launcher still installed. The phone was not wiped.
- **[V] Two more attempts, also refused** (21:13 and 21:15, logs in `backups/fastboot-unlock-try2-*.txt`). `oem unlock` answered `Unlock bootloader fail.` both times; `oem unlock-go` answered `unknown cmd.`. The phone stayed locked and booted normally.
- **[V]** `oem get_identifier_token` works on this phone. The token it returns is the serial number in hex.
- **[O]** The remaining known route is a signed identifier token with `flashing unlock_bootloader`. No signed token has been sent; it needs its own research, explanation and approval.

## 2026-12-27 — Project published

- At the owner's request the repo is made public, including the device reports, bootloader logs, launcher APKs and the development signing key.
- **The signing key `builds/keys/swordos-dev.jks` is public, so its signature proves nothing about who built an APK.** Use a new, private key for any build meant for other people.
- The system image, its base image and the Termux APK exceed GitHub's 100 MB file limit and are attached to release `v0.2.0`. The Android SDK in `tools/` is left out: it is Google's download under its own licence.
