# SwordOS feature roadmap

- Agreed 2026-12-13. You chose all 60 proposed features **except the Debian items (#41 Debian setup wizard, #45 chroot Debian)**.
- Legend: **Now** = works as an app on the current locked phone · **OS** = needs SwordOS installed as the system (after the bootloader unlock).
- Status: ☐ planned · ◐ in progress · ☑ done and tested on the device · ✗ dropped.

## Batch 1: launcher settings and personalisation (Now)
| # | Feature | Status |
|---|---|---|
| 3 | Grid size and icon size | ◐ built, not yet tested on device |
| 6 | Hide apps from the drawer (PIN later, with #56) | ◐ built, not yet tested on device |
| 7 | Rename app labels | ☑ |
| 12 | Swipe down on home opens notifications | ☑ |
| 15 | A–Z fast scroll in All apps | ☑ |
| 16 | "Most used" section | ☑ |
| 18 | Dark / light / auto theme and accent colour | ☑ (auto→light verified; dark/accent built) |
| 20 | Backup and restore home layout | ◐ built, not yet tested on device |
| 22 | Arabic translation and RTL | ◐ built, not yet tested on device |
| 25 | Hijri date under the clock | ☑ |
| 40 | Linux (Termux) button | ◐ button shown; tap not tested (Termux not installed yet) |
| — | SwordOS settings screen (hosts all of the above) | ☑ |

## Batch 2: home screen power features (Now)
| # | Feature | Status |
|---|---|---|
| 1 | Drag and drop | ☑ |
| 2 | Multiple home pages | ☑ |
| 4 | Drop app on app = folder | ☑ |
| 5 | Folder colours and icons | ☑ (colours) |
| 8 | Icon packs | ◐ built; no icon pack installed to test |
| 9 | Notification badges | ◐ built; needs Notification access to test |
| 10 | Widgets | ◐ built; needs your Allow tap to test |
| 13 | Gesture shortcuts | ☑ (double-tap verified) |
| 14 | Drawer categories | ☑ |
| 17 | Universal search (contacts, settings, calculator) | ☑ calculator + settings; contacts need permission |
| 21 | App shortcuts on long-press | ◐ built; needs SwordOS as default home |

## Batch 3: productivity, wellbeing, tools (Now)
| # | Feature | Status |
|---|---|---|
| 11 | Double-tap to lock | ☐ |
| 23 | Notes and to-do panel | ☐ |
| 24 | Prayer times and Qibla | ☐ |
| 26 | Screen-time summary | ☐ |
| 27 | Focus mode | ☐ |
| 28 | App timers | ☐ |
| 29 | Control Center (RAM/CPU/temperature) | ☐ |
| 30 | One-tap free RAM | ☐ |
| 31 | On-phone benchmark | ☐ |
| 56 | App lock (PIN) | ☐ |
| 59 | Ad/tracker DNS blocking | ☐ |

## Batch 4: Linux and privacy (Now)
| # | Feature | Status |
|---|---|---|
| 42 | Dev bundles (Python, C/C++, Node, Git+SSH) | ☐ |
| 43 | SSH server toggle | ☐ |
| 44 | /sdcard sharing | ☐ |
| 46 | Linux widget | ☐ |
| 57 | Privacy dashboard | ☐ |
| 58 | Per-app firewall | ☐ |

## OS batch: system image (OS, verified only after install)
| # | Feature | Status |
|---|---|---|
| 32 | Debloat manager | ☐ |
| 33 | Performance profiles | ☐ |
| 34 | zRAM tuning | ☐ |
| 35 | Go mode | ☐ |
| 36 | Background limit | ☐ |
| 37 | Animation speed | ☐ |
| 38 | Battery info / charge limit | ☐ |
| 39 | Boot optimisation | ☐ |
| 47 | Notification shade | ☐ |
| 48 | Quick settings | ☐ |
| 49 | Lock screen | ☐ |
| 50 | Live recents | ☐ |
| 51 | Status bar | ☐ |
| 52 | System-wide theme | ☐ |
| 53 | Boot animation | ☐ |
| 54 | SwordOS Settings | ☐ |
| 55 | Navigation: hideable three-button bar, and smooth iPhone-style gestures with live recents (requested 2026-12-13) | ☐ |
| 60 | Remove Transsion tracking | ☐ |

## Dropped
- ✗ #41 Debian setup wizard
- ✗ #45 chroot Debian

The Debian step is also removed from `linux/swordos-linux.sh`.
