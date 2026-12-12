# itel A50C (A669L) — Phase 1 Device Report

- Source data: `device/recon/20261212-223004-140777053N001724/` (56 files, collected read-only over ADB on 2026-12-12) and `kernel/stock-5.15.180-config` (the device's own `/proc/config.gz`).
- Markers: **[V]** verified on the device · **[S]** external source, not yet confirmed · **[O]** open question.
- Nothing on the phone was modified.

## 1. Identity [V]
| Property | Value |
|---|---|
| Marketing name | itel A50C (`persist.sys.tran.device.name`) |
| Model / device | `itel A669L` / `itel-A669L` |
| Product (variant) | **`A669L-OP-F1`** (OP = operator/open-market build; India builds are "IN") |
| Serial | `140777053N001724` |
| Fingerprint | `Itel/A669L-OP-F1/itel-A669L:14/UP1A.231005.007/260320V1338:user/release-keys` |
| Display ID | `A669L-SQ375ABDEFGHIJ-UGo-OP-F1-260320V1338` |
| Build flavor | `tssi_arm_itel_go-user`: a Transsion shared system image, **ARM 32-bit, Android Go** |
| Android / SDK | 14 / 34; first API level 34 |
| Security patch | system 2026-04-01; vendor 2025-09-05 |
| Vendor / ODM | **Android 13** (`TP1A.220624.014`), VNDK 33, `ro.board.api_level=33` (an Android 14 system on an Android 13 vendor) |
| Skin | itelOS 14.0.1 (`ro.tranos.version`) |
| GMS | Yes, Go edition (`ro.com.google.gmsversion=14_202403.go`). Play Services 26.18.33 updated in `/data`; base `GmsCoreGo` in `/product`; Play Store 51.4.19 |

## 2. SoC, CPU, GPU [V]
| Property | Value |
|---|---|
| SoC | Marketed as **Unisoc T603**. The platform underneath is **`sp9863a`** (SC9863A "SharkL3" family): the kernel has `CONFIG_SPRD_SC9863A_CLK=y` and `ro.hardware=s9863aA669L_go_32b` |
| CPU | 8 × **Cortex-A55** (part `0xd05`) in 2 clusters: cpu0-3 at 768 MHz–1.2 GHz (capacity 682), cpu4-7 at 768 MHz–1.8 GHz (capacity 1024) |
| CPU governor | `uscfreq` (a Unisoc governor). schedutil, performance and others are also available. Unisoc WALT scheduler (`CONFIG_SCHED_WALT`, `UNISOC_SCHED`, uclamp) |
| GPU | **Imagination PowerVR Rogue GE8322**, OpenGL ES 3.2 (DDK 1.18@6267915). Vulkan HAL `vulkan.sp9863a.so` present; devfreq node `60000000.gpu` (not readable without root) |
| Display | 540 × 1208 at **60 Hz only**, 240 dpi (density 1.5), notch cutout 72 × 54 px top-centre |

## 3. The deciding finding: a fully 32-bit system [V]
- `uname -m` = **`armv7l`**. The kernel config header reads `Linux/arm 5.15.180`, with `CONFIG_HIGHMEM=y` and `VMSPLIT_3G`.
- `ro.product.cpu.abilist=armeabi-v7a,armeabi`, and `abilist64` is empty.
- The A55 cores can run 64-bit code, but **the kernel and all userspace are 32-bit ARM.**

Consequences:
1. **64-bit-only apps cannot be installed.** This matters more every year as Play moves to 64-bit-only builds.
2. **The Linux environment must be armhf/armv7.** arm64 Debian, Ubuntu or Alpine will not run.
3. **GKI does not apply.** GKI is arm64-only, so this is a vendor 32-bit build of the android13-5.15 common kernel (`5.15.180-android13-8-…-dirty-ab1250`).
4. **Most custom ROMs and GSIs are arm64 and will not boot.** A GSI would have to be an **`arm32_binder64` ("a64")** GSI. Evidence: the 5.15 config has no `CONFIG_ANDROID_BINDER_IPC_32BIT` option (upstream dropped the legacy 32-bit binder ABI before 5.x, so binder always uses the 64-bit ABI), and `ro.zygote=zygote32`. This is inferred from the config, [S/O]; confirm against kernel source or a test boot. Few maintained GSIs ship an a64 build.
5. Building a 64-bit kernel would require Unisoc's vendor driver source, which is not available (see §8). So **staying 32-bit is a hard constraint for now.**

## 4. Memory [V]
| Metric | Value (device in use, ~uptime at capture) |
|---|---|
| MemTotal | 1,914,964 kB (1.83 GiB visible to Linux from the 2 GB fitted). LowMem 585 MiB + HighMem 1.25 GiB |
| MemAvailable | 894,120 kB |
| zRAM swap | 1,436,216 kB total (lz4 is the compiled default); 478 MB swapped into 152 MB of physical memory |
| "RAM expansion" | Implemented as zRAM plus a possible backing device (`persist.vendor.zram_bdev_add_once=0`). **It is not physical RAM.** [O] Swapfile/backing-dev size needs root to read |
| Profile | `ro.config.low_ram=true` (Android Go); lmkd is PSI-based (`ro.lmk.*` tuned: `swap_free_low_percentage=20`, `thrashing_limit_critical=500`, `filecache_min_kb=110592`) |
| CMA | 32 MiB, fully allocated |
| Kernel | `CONFIG_LRU_GEN` (MGLRU) **not set**; PSI enabled |

The heaviest processes at capture (PSS):

| Process | PSS |
|---|---|
| `com.android.settings.intelligence` | 337 MB (abnormal, likely a leak; open) |
| `system_server` | 229 MB |
| SystemUI | 177 MB |
| Settings | 133 MB |
| GMS (three processes) | 355 MB combined |
| Gboard | 117 MB |
| Messages | 125 MB |
| Transsion and third-party services (`dynamicbar`, `hoffnung` ×2, `transsnet.store`, `trancare`, `idea.questionnaire`) | about 470 MB combined |

**Important:** this was not a clean post-boot measurement. A controlled baseline (cold boot, 3 minutes idle, then measure) is scheduled for the benchmark phase.

## 5. Storage and partitions [V]
- **eMMC** (`mmcblk0`, with boot0/boot1 holding SPL a/b). It is not UFS, so I/O will be slow.
- **Virtual A/B with compression** and **dynamic partitions** (`super` = p44). The **active slot is `_b`**.
- Logical partitions in `super`, by size:

  | Partition | Size |
  |---|---|
  | `system` | 510 M |
  | `system_ext` | 655 M |
  | `product` | 1.4 G |
  | `vendor` | 352 M |
  | `odm` | 102 M |
  | `vendor_dlkm` | 4 M |

  All are read-only and 100 % full (erofs/ext4, verity).
- `/data`: 53 G f2fs/ext4, **file-based encryption**, 8.7 G used.
- 71 physical partitions, including:

  | Group | Partitions |
  |---|---|
  | Boot and verification | `boot_a/b`, `init_boot_a/b`, `vendor_boot_a/b`, `dtb_a/b`, `dtbo_a/b`, `vbmeta_*` (system, system_ext, vendor, product, odm) |
  | Modem and calibration (**critical; never touch**) | `l_modem_*`, `l_fixnv1/2_*`, `l_runtimenv1/2`, `l_gdsp/ldsp_*`, `prodnv`, `miscdata`, `persist` (FRP), `calinv`, `tranfs`, `transec`, `tkv_*` |
  | Low-level boot | `uboot_a/b` (bootloader), `sml_a/b`, `trustos_a/b`, `teecfg_a/b`, `hypervsior_a/b` |

  Full list: `block_byname.txt`.
- `init_boot` exists, so on Android 13+ launches the **ramdisk lives in `init_boot`**. This is the partition Magisk patches.

## 6. Boot and security state [V]
| Property | Value |
|---|---|
| Bootloader | **Locked** (`ro.boot.flash.locked=1`, `vbmeta.device_state=locked`) |
| Verified boot | **green**, dm-verity enforcing, AVB 1.2 |
| OEM unlock | `sys.oem_unlock_allowed=0`; `ro.oem_unlock_supported` unset. [O] Whether a working "OEM unlocking" toggle exists in Developer options has not been checked |
| SELinux | Enforcing |
| Encryption | FBE (`ro.crypto.type=file`) |
| Fastboot | [O] Untested. Itel/Unisoc devices often have a locked or limited fastboot. Testing needs `adb reboot bootloader` (non-destructive), but I have not run it |
| Root | None |

## 7. Kernel capabilities for Linux integration [V, from the device's own config]
| Feature | State | Meaning |
|---|---|---|
| `USER_NS` | **not set** | No rootless containers (Podman rootless, bubblewrap, unprivileged LXC) |
| `PID_NS` | **not set** | No Docker, LXC or systemd-nspawn, even with root |
| `IPC_NS`, `SYSVIPC`, `POSIX_MQUEUE` | **not set** | SysV shared memory and message queues are missing. Some software (for example PostgreSQL) needs emulation |
| `UTS_NS`, `NET_NS` | set | |
| `CGROUPS`, `MEMCG`, `CPUSETS`, `FREEZER`, `CGROUP_BPF` | set (v1 + v2 mixed) | `CGROUP_PIDS` and `CGROUP_DEVICE` are not set |
| `OVERLAY_FS`, `FUSE_FS`, `BLK_DEV_LOOP`, `BINFMT_MISC` | set | chroot on a loop image is feasible **with root** |
| `VETH`, `BRIDGE`, `TUN`, `NF_NAT` | set | |
| `KVM` | not set | No virtualisation (expected on ARMv7 with LPAE off) |
| `ZRAM` (lz4), `ZSMALLOC`, `PSI`, `UCLAMP_TASK` | set | |
| `MODULES` | set | Loadable modules exist, but building them needs matching source and signing, if enforced (open) |

**Conclusion:**
- **Without root:** Linux runs only as **proot** userspace (Termux-style, armhf), which costs performance on syscall-heavy work.
- **With root:** a real **chroot** Debian/Alpine armhf on a loop image becomes possible and runs at near-native speed.
- **True containers (Docker/LXC) are not possible** on this kernel. **A separate mainline Linux kernel or postmarketOS-style OS is not realistic:** there is no source for the vendor drivers (modem, PowerVR, display, Wi-Fi/BT/GNSS over SIPC).

## 8. External research [S]
| Topic | Finding | Status |
|---|---|---|
| Kernel source | No published itel/Transsion kernel source for A669L found in a first search. A GPL source request to itel/Transsion is the legitimate path | [O] |
| Stock firmware | Firmwarefile.com and the Hovatek forum list SPD/PAC flash files for the A669L (IN and OP builds, 2025–2026 dates). These are third-party mirrors with unverified integrity, and **the exact build `260320V1338` / OP-F1 has not yet been matched** | [O]. **This blocks Phase 3** |
| Bootloader unlock | No official itel unlock found. Unisoc's SC9863A BootROM has a known flaw (CVE-2022-38694). The community tool TomKing062/CVE-2022-38694_unlock_bootloader uses it to unlock some SC9863A/T6xx devices. Per-device support requires matching FDL/BootROM data | **Not verified for the A669L.** Treated as research only; any use needs your approval and a verified full backup first |

## 9. Hardware inventory [V where noted]
| Item | Details |
|---|---|
| Battery [V] | Li-ion, USB charging up to 1.5 A / 5 V. **Level at capture was 17 %, so charge before benchmarking** |
| Thermal [V] | Readable zones: `battery`, `board-thmzone`. sysfs zones are root-only. Status 0 |
| Telephony | Unisoc modem over SIPC; IMS service `com.spreadtrum.ims` present (VoLTE) |
| Wi-Fi / BT / GNSS | Unisoc WCN (`UNISOC_WCN_BSP`, `UNISOC_GNSS` modules) |
| Camera | HAL `unisoc` |
| Sensors | HAL `unisoc` with sensor hub. Full lists are in `sensors.txt`, `camera.txt` and `input.txt` |

## 10. Packages [V]
- 302 packages: 275 system, 27 user-installed, 3 disabled.
- Package-level debloat analysis (with a reason for each removal and a restore path) happens in Phase 4/5.

## 11. Open questions (next actions)
1. Does Developer options show an "OEM unlocking" toggle, and can it be turned on? You can check this on screen; it does not unlock anything by itself.
2. Fastboot: what does `adb reboot bootloader` lead to? Needs your OK, though it is non-destructive.
3. Find which maintained GSIs still ship `arm32_binder64` builds (TrebleDroid, LineageOS GSI forks, and others).
4. Obtain and verify stock firmware for **exactly** `A669L-OP-F1 260320V1338`, or the nearest build.
5. Measure a clean baseline: boot time, idle RAM, app launch, storage I/O.
