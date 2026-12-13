# Stock baseline — itel A50C (A669L-OP-F1, build 260320V1338)

- Raw data: `benchmarks/results/stock-20261213-142014/` (boot data copied from `stock-bootonly-20261213-140843/`).
- Reproduce: `benchmarks/run_baseline.sh <label>`. Compare: `python3 benchmarks/summarize.py <stock_dir> <new_dir>`.
- Conditions: 2026-12-13, battery 100 % on laptop USB power, stock firmware with your normal apps installed (27 user apps), Wi-Fi state as normal, screen on at the home screen during the idle period.

## Results
| Metric | Stock value |
|---|---|
| Boot: `adb reboot` → `sys.boot_completed` (wall clock) | **52.6 s** |
| Boot: kernel start → zygote (`boot_progress_start`) | 8.9 s |
| Boot: zygote preload | 3.4 s (10.5 → 13.9 s) |
| Boot: package manager scan | 6.2 s (16.2 → 22.4 s) |
| Boot: PMS ready → AMS ready | **5.8 s** (23.2 → 29.0 s) |
| Boot: `enable_screen` / boot animation done | 34.1 s / 39.1 s |
| Idle MemAvailable | **990 MB** (of 1,915 MB) |
| Idle "Used RAM" (dumpsys) | 1,038 MB |
| Idle swap in use (zRAM) | 327 MB, compressed into 115 MB |
| Processes at idle (`ps -A`, including kernel threads) | 478 |
| Idle CPU busy (60 s window) | 0.31 % |
| App launch, median of 7 apps × 5 runs | **831 ms** |
| Settings / Calculator / Clock | 604 / 621 / 911 ms |
| Messages / Chrome / Camera / Play Store | 757 / 837 / 831 / 1,075 ms |
| First launch is 30–65 % slower than later runs | e.g. Clock 1,511 vs 911 ms |
| Settings scroll: frames / janky | 1,133 / 7 (**0.62 %**) |
| Settings scroll frame time p50 / p90 / p99 | 18 / 19 / 20 ms |
| Sequential write, 1 GiB with fsync | **205 MB/s** |
| Sequential read, 1 GiB after cache eviction | **170 MB/s** |

## Top idle memory users (RSS)
| Process | RSS |
|---|---|
| GMS | 215 MB |
| `system_server` | 198 MB |
| `gms.persistent` | 169 MB |
| SystemUI | 142 MB |
| itel launcher | 106 MB |
| `transsnet.store` | 98 MB |
| Gboard | 95 MB |
| `com.android.phone` | 88 MB |
| `transsion.plat.appupdate.ui` | 85 MB |
| Facebook Lite | 80 MB |
| Settings | 79 MB |
| `hoffnung.mobile.service` | 77 MB |

## Caveats (read before comparing)
- **Idle was measured about 14 minutes after boot, not 3.** The first run stalled at the unlock check (a pipefail/`grep -q` bug, now fixed) and was restarted with `--no-reboot`. Future runs measure at boot + unlock + 180 s. Re-run stock with the fixed script before drawing conclusions about idle RAM.
- **Launch times are process-cold, not page-cache-cold.** Without root, page caches can't be dropped.
- **I/O figures are decimal MB/s.** The read figure is only approximately uncached: a 1.5 GB file was written to push the 1 GiB test file out of the 1.9 GB page cache.
- **The battery temperature sensor looks unreliable** (37.7 °C → 14.5 °C → 13.6 °C within an hour on a desk). Use `board-thmzone` for thermal context.
- **Scroll smoothness on Settings is already good** (0.6 % jank at 60 Hz). The UI budget is about responsiveness and memory, not frame rate.

## What the numbers suggest (hypotheses to test, not results)
1. **Memory is the main lever.**
   - Vendor and third-party resident processes (`transsnet.store`, `appupdate.ui`, `hoffnung`, `dynamicbar`, `trancare`, `idea.questionnaire`, …) together hold hundreds of MB at idle.
   - Stopping them should raise MemAvailable and reduce zRAM traffic.
   - Fewer forced restarts of apps should follow.
2. **The AMS-ready phase (5.8 s) and the PMS scan run at boot.** Fewer packages and fewer boot-start receivers may shorten boot.
3. **The stock launcher uses 106 MB RSS.** A lean SwordOS launcher should aim for well under half of that, and should be measured to confirm.
