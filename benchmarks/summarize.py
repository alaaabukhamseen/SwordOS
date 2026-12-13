"""Summarise one benchmark result directory into summary.json + a text table.

Usage: python3 benchmarks/summarize.py <result_dir> [<other_result_dir>]
With two dirs, prints a side-by-side comparison (second vs first).
"""
import json
import re
import statistics
import sys
from pathlib import Path


def _read(d: Path, name: str) -> str:
    p = d / name
    return p.read_text(errors="replace") if p.exists() else ""


def _meminfo(text: str) -> dict:
    out = {}
    for line in text.splitlines():
        m = re.match(r"(\w+(?:\(\w+\))?):\s+(\d+) kB", line)
        if m:
            out[m.group(1)] = int(m.group(2))
    return out


def _dd_rate(text: str):
    # toybox: "1073741824 bytes (1.0 G) copied, 7.123 s, 143 M/s"
    m = re.search(r"(\d+) bytes .*copied, ([\d.]+) s", text)
    if not m or float(m.group(2)) <= 0:
        return None
    return round(int(m.group(1)) / float(m.group(2)) / 1e6, 1)  # MB/s


def summarize(d: Path) -> dict:
    s: dict = {"dir": d.name, "fingerprint": _read(d, "fingerprint.txt").strip()}

    wall = _read(d, "boot_wall.txt").split()
    if len(wall) == 2:
        s["boot_wall_s"] = round(float(wall[1]), 1)
    ev = {}
    for line in _read(d, "boot_events.txt").splitlines():
        m = re.search(r"(boot_progress_\w+|sf_stop_bootanim|wm_boot_animation_done): (\d+)", line)
        if m and m.group(1) not in ev:
            ev[m.group(1)] = int(m.group(2))
    if ev:
        s["boot_events_ms"] = ev

    mi = _meminfo(_read(d, "meminfo_idle.txt"))
    if mi:
        s["idle_mem_kb"] = {k: mi.get(k) for k in
                            ("MemTotal", "MemFree", "MemAvailable", "Cached",
                             "AnonPages", "SwapTotal", "SwapFree")}
    dm = _read(d, "dumpsys_meminfo_idle.txt")
    for key in ("Used RAM", "Free RAM", "Lost RAM"):
        m = re.search(key + r":\s+([\d,]+)K", dm)
        if m:
            s.setdefault("idle_dumpsys_kb", {})[key] = int(m.group(1).replace(",", ""))
    m = re.search(r"ZRAM:\s+([\d,]+)K physical used for\s+([\d,]+)K in swap", dm)
    if m:
        s.setdefault("idle_dumpsys_kb", {})["zram_physical"] = int(m.group(1).replace(",", ""))
        s["idle_dumpsys_kb"]["swap_used"] = int(m.group(2).replace(",", ""))
    processes = _read(d, "ps_idle.txt").splitlines()
    if processes:
        s["idle_process_count"] = len(processes) - 1

    a = _read(d, "cpu_stat_a.txt").split()
    b = _read(d, "cpu_stat_b.txt").split()
    if len(a) > 5 and len(b) > 5:
        va, vb = list(map(int, a[1:9])), list(map(int, b[1:9]))  # guest time is already in user/nice
        tot = sum(vb) - sum(va)
        idle = (vb[3] + vb[4]) - (va[3] + va[4])
        if tot > 0:
            s["idle_cpu_busy_pct"] = round(100 * (tot - idle) / tot, 2)

    launches: dict = {}
    for line in _read(d, "launch.tsv").splitlines():
        fields = line.split("\t")
        if len(fields) != 5:
            continue  # interrupted capture
        comp, _i, tt, _wt, _st = fields
        if tt.isdigit():
            launches.setdefault(comp.split("/")[0], []).append(int(tt))
    if launches:
        s["launch_ms"] = {k: {"median": statistics.median(v), "min": min(v), "max": max(v), "n": len(v)}
                          for k, v in launches.items()}
        # first run is fully cold (code/page cache), later runs are process-cold only
        s["launch_ms_median_all"] = statistics.median([x for v in launches.values() for x in v])

    gfx = _read(d, "gfxinfo_settings.txt")
    g = {}
    for key, pat in (("frames", r"Total frames rendered: (\d+)"),
                     ("janky", r"Janky frames: (\d+) \(([\d.]+)%\)"),
                     ("p50_ms", r"50th percentile: (\d+)ms"),
                     ("p90_ms", r"90th percentile: (\d+)ms"),
                     ("p95_ms", r"95th percentile: (\d+)ms"),
                     ("p99_ms", r"99th percentile: (\d+)ms")):
        m = re.search(pat, gfx)
        if m:
            g[key] = int(m.group(1))
            if key == "janky":
                g["janky_pct"] = float(m.group(2))
    if g:
        s["scroll_settings"] = g

    s["io_seq_write_MBps"] = _dd_rate(_read(d, "io_write.txt"))
    s["io_seq_read_MBps"] = _dd_rate(_read(d, "io_read.txt"))

    def lvl(t):
        m = re.search(r" level: (\d+)", t)
        return int(m.group(1)) if m else None
    s["battery_start_end"] = [lvl(_read(d, "battery_start.txt")), lvl(_read(d, "battery_end.txt"))]
    return s


def _flat(s: dict, prefix="") -> dict:
    out = {}
    for k, v in s.items():
        if isinstance(v, dict):
            out.update(_flat(v, f"{prefix}{k}."))
        elif isinstance(v, (int, float)) and not isinstance(v, bool):
            out[prefix + k] = v
    return out


def main() -> None:
    dirs = [Path(p) for p in sys.argv[1:]]
    sums = []
    for d in dirs:
        s = summarize(d)
        (d / "summary.json").write_text(json.dumps(s, indent=2))
        sums.append(s)
    if len(sums) == 1:
        for k, v in _flat(sums[0]).items():
            print(f"{k:55s} {v}")
    else:
        a, b = _flat(sums[0]), _flat(sums[1])
        print(f"{'metric':55s} {'A':>12s} {'B':>12s} {'delta%':>8s}")
        for k in a:
            if k in b:
                d = f"{100 * (b[k] - a[k]) / a[k]:+.1f}" if a[k] else ""
                print(f"{k:55s} {a[k]:>12} {b[k]:>12} {d:>8s}")


if __name__ == "__main__":
    main()
