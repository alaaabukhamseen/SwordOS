# Tier 1 debloat: measured effect (build 261110V1375)

- **Compared:** `stock-261110V1375-20261213-150921` vs `tier1-261110V1375-20261213-153512`. One run each, same script and conditions (reboot, unlock, 180 s idle, battery 100 %).
- **Verified:** the run recorded `disabled_packages.txt` after reboot. All 8 Tier 1 packages were disabled, and none appeared in the idle process list.

| Metric | Stock | Tier 1 | Change |
|---|---|---|---|
| RAM in use at idle (dumpsys "Used RAM") | 1,197 MB | 1,105 MB | **−92 MB (−7.7 %)** |
| Swap in use (zRAM) | 613 MB | 519 MB | **−94 MB (−15 %)** |
| zRAM physical | 208 MB | 183 MB | −25 MB |
| MemAvailable | 965 MB | 981 MB | +16 MB (+1.6 %) |
| Idle CPU busy | 7.1 % | 4.0 % | −3.1 points (noisy, post-OTA activity) |
| Processes at idle | 623 | 600 | −23 |
| Boot to `boot_completed` | 51.1 s | 51.2 s | no change |
| Median app launch (7 × 5) | 895 ms | 949 ms | +6 %, **within run-to-run noise** |
| Settings scroll jank | 0.88 % | 0.69 % | within noise |
| Seq. write / read | 197 / 159 MB/s | 104 / 148 MB/s | write varies strongly between runs (eMMC GC/thermal); not attributable |

**Conclusion:** Tier 1 cuts idle RAM use and swap pressure by roughly 90 MB. It makes no measurable difference to boot time, launch speed or smoothness. Launch and I/O differences need several runs per state before any claim can be made.

**Incident:**
- **What happened:** the first Tier 1 run (`INVALID-tier1-reverted-*`) was void. The phone rebooted 8 s after `pm disable-user`, before PackageManager had saved the new state, so all packages came back enabled.
- **Tooling fix:**
  - `debloat.sh apply` now waits 45 s and verifies state 3.
  - `run_baseline.sh` records disabled packages after boot.
