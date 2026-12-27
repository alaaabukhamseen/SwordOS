# SwordOS

A custom, performance-first Android-based OS with an integrated Linux environment, for the **itel A50C (A669L, Unisoc T603)**.

Current phase: **Phase 1, device reconnaissance**. See `documentation/research-log.md`.

| Dir | Purpose |
|---|---|
| `research/` | External research notes and sources |
| `device/recon/` | Raw read-only output from the phone (one folder per run) |
| `firmware/` | Stock firmware metadata (large binaries are in the GitHub release) |
| `kernel/` | Kernel source and config research |
| `android/` | ROM / overlay / debloat work |
| `linux/` | Linux userspace integration |
| `interface/` | Custom launcher, SystemUI and settings work |
| `scripts/` | Tooling (`scripts/recon/device_recon.sh` is read-only) |
| `builds/` | Launcher APK and public development key; the system image is in the GitHub release |
| `benchmarks/` | Baseline and comparison measurements |
| `documentation/` | Reports, design docs, research log |
| `backups/` | Bootloader logs and the launcher APK pulled from the phone |

## Safety rule
Nothing destructive is done to the phone (bootloader unlock, flashing, partition writes, wipes) without the owner's explicit approval of the exact command, its risks, and the recovery plan.
