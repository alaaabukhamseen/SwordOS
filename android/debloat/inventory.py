"""Build a per-package evidence table from read-only ADB dumps.

Inputs (all collected by android/debloat/collect.sh into one directory):
  sys.txt            pm list packages -f -U -s
  dumpsys_pkgs.txt   dumpsys package packages
  boot_rx.txt        uniq -c of BOOT_COMPLETED receiver packages
  launcher.txt       packages with a LAUNCHER activity
  ps.txt             ps -A -o RSS,NAME
  idle_whitelist.txt dumpsys deviceidle whitelist
  overlays.txt       cmd overlay list
  labels.tsv         (optional) package<TAB>label from aapt2 badging

Output: TSV on stdout, one row per system package.
"""
import re
import sys
from pathlib import Path

d = Path(sys.argv[1])


def lines(name):
    p = d / name
    return p.read_text(errors="replace").splitlines() if p.exists() else []


pkgs = {}
for ln in lines("sys.txt"):
    m = re.match(r"package:(.+)=([\w.]+) uid:(\d+)", ln)
    if m:
        path, name, uid = m.groups()
        part = path.split("/")[1]
        pkgs[name] = {"path": path, "part": part, "uid": uid}

# dumpsys package: split into "Package [name]" sections
cur = None
for ln in lines("dumpsys_pkgs.txt"):
    m = re.match(r"\s{2}Package \[([\w.]+)\]", ln)
    if m:
        cur = pkgs.get(m.group(1))
        if cur is not None:
            cur.setdefault("_seen", 0)
            cur["_seen"] += 1  # >1 = updated system app (data + system copies)
        continue
    if cur is None:
        continue
    s = ln.strip()
    if s.startswith("versionName=") and "ver" not in cur:
        cur["ver"] = s.split("=", 1)[1]
    elif s.startswith("pkgFlags=["):
        cur["persistent"] = "PERSISTENT" in s
    elif s.startswith("privateFlags=["):
        cur["priv"] = "PRIVILEGED" in s
    elif s.startswith("User 0:"):
        m2 = re.search(r"enabled=(\d)", s)
        cur["enabled"] = m2.group(1) if m2 else "?"
        cur["installed0"] = "installed=true" in s

boot = {}
for ln in lines("boot_rx.txt"):
    parts = ln.split()
    if len(parts) == 2:
        boot[parts[1]] = int(parts[0])
launcher = set(lines("launcher.txt"))
whitelist = set()
for ln in lines("idle_whitelist.txt"):
    parts = ln.split(",")
    if len(parts) >= 2:
        whitelist.add(parts[1].strip())
rss = {}
for ln in lines("ps.txt")[1:]:
    parts = ln.split(None, 1)
    if len(parts) == 2 and parts[0].isdigit():
        base = parts[1].split(":")[0]
        rss[base] = rss.get(base, 0) + int(parts[0])
overlay_targets = {}
target = None
for ln in lines("overlays.txt"):
    if ln and not ln.startswith(" ") and not ln.startswith("["):
        target = ln.strip()
    m = re.search(r"\]\s+([\w.]+)", ln)
    if m and target:
        overlay_targets[m.group(1)] = target
labels = {}
for ln in lines("labels.tsv"):
    k, _, v = ln.partition("\t")
    labels[k] = v

cols = ["package", "label", "partition", "path", "version", "updated", "priv", "persistent",
        "enabled", "launcher", "boot_rx", "idle_whitelist", "rss_kb", "overlay_target"]
print("\t".join(cols))
for name in sorted(pkgs):
    p = pkgs[name]
    print("\t".join(str(x) for x in [
        name, labels.get(name, ""), p["part"], p["path"], p.get("ver", ""),
        "Y" if p.get("_seen", 0) > 1 or p["part"] == "data" else "",
        "Y" if p.get("priv") else "", "Y" if p.get("persistent") else "",
        p.get("enabled", "?"), "Y" if name in launcher else "", boot.get(name, ""),
        "Y" if name in whitelist else "", rss.get(name, ""), overlay_targets.get(name, ""),
    ]))
