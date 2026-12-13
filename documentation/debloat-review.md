# Debloat review: itel A50C, stock build 260320V1338

**Status: PROPOSAL. Nothing has been changed on the phone.**

**Evidence** for each of the 275 system packages is in `android/debloat/inventory-stock-260320V1338.tsv`:
- partition and path
- version
- whether it is an updated system app
- privileged / persistent flags
- enabled state
- launcher activity
- boot receivers
- idle whitelist
- RSS
- overlay target

Labels and permissions come from `aapt2 dump badging` on the pulled APKs. The 20 `/vendor` and `/odm` APKs couldn't be pulled (permission), and all of those are kept. Memory figures are from the stock baseline idle snapshot (`benchmarks/results/stock-20261213-142014/ps_idle.txt`).

## How it works
- **Mechanism:** `pm disable-user --user 0 <pkg>`. The app can no longer run or start at boot.
- **What stays untouched:** the APK, its data, and the system partitions.
- **Locked bootloader and OTA:** both are fine.
- **Tool:** `android/debloat/debloat.sh`:
  - `plan <profile>`: dry run (already done for tiers 1 and 2; output below).
  - `apply <profile>`: records the prior state in `backups/debloat/state-*.tsv`, then disables.
  - `restore <state-file>`: re-enables exactly what that run disabled.
  - `restore-all <profile>`: re-enables everything in a profile.
- **Manual restore:** if this computer is unavailable, use Settings → Apps → (show system) → app → Enable. A factory reset also restores everything.
- **Hard-coded protected list:** the tool refuses to touch the following, whatever a profile says:
  - core OS, telephony/IMS, Wi-Fi/BT, GMS/Play Store, Gboard
  - the default dialer (`com.sh.smart.caller`), SMS, browser and emergency apps
  - the current launcher
  - the system updater
  - all Unisoc/Spreadtrum components
  - itel framework-level packages whose role is unknown
- **RSS caveat:** RSS counts shared memory more than once, so the real RAM gain will be smaller than the sum shown. It will be **measured** with `benchmarks/run_baseline.sh` after each tier, not estimated.

## Tier 1: recommended (8 packages)
The function is clear, and an equivalent from Google or Android stays installed.

| Package | What it is (evidence) | What you lose |
|---|---|---|
| `com.transsnet.store` | **Palm Store**, itel's app store. 98 MB RSS at idle; can install apps; starts at boot | Nothing; Play Store stays |
| `com.transsion.plat.appupdate` | **App Update**. 2 processes, 160 MB RSS at idle; can install and delete apps | itel apps stop self-updating this way. System updates are separate and kept |
| `com.idea.questionnaire` | **Feedback** surveys. 92 MB seen running on 12 Dec; asks for contacts and camera | itel surveys |
| `com.facebook.appmanager` | **Meta App Manager** (preload updater); starts at boot | Facebook Lite still updates through Play |
| `com.facebook.services` | **Meta Services**; starts at boot | Same as above |
| `com.facebook.system` | **Meta App Installer**; can install and delete apps | Same as above |
| `com.talpa.hibrowser` | **Hola** browser (Chrome is your default) | The Hola app |
| `android.autoinstalls.config.transsion.device` | **PlayAutoInstall**: list of promoted apps pushed during setup | Nothing after setup |

## Tier 2: test one at a time (9 packages)
These are resident itel services whose **exact function isn't documented**. The "assumed" entries are my reading of the label and permissions, not confirmed. Disable one, use the phone for a day, then continue.

| Package | Evidence | Risk / what to check |
|---|---|---|
| `com.hoffnung` ("TPMS") | 2 processes, 138 MB RSS; very broad privileges (delete packages, usage stats, location, secure settings) | Assumed itel push/marketing service. Check that normal app notifications still arrive |
| `com.transsion.statisticalsales` ("SalesStatistics") | 69 MB RSS; starts at boot | Sales/activation reporting. Check warranty status in Carlcare **before** disabling |
| `com.transsion.trancare` ("Trancare") | 73 MB RSS; usage stats, phone state | Assumed telemetry |
| `com.transsion.uxdetector` ("Uxdetector") | 53 MB RSS; reads the package list | Assumed UX telemetry |
| `com.transsion.batterylab` ("Battery lab") | 54 MB RSS; location, internet | May affect itel's battery-saver features. Compare battery life |
| `com.transsion.dynamicbar` ("Dynamic Bar") | 96 MB seen on 12 Dec | The island-style status bar feature goes away |
| `com.transsion.phonemaster` ("Phone Master") | Cleaner/booster app | Settings shortcuts into Phone Master may break |
| `com.transsion.phonemanager` | Phone Master's service | Same as above |
| `com.transsion.carlcare` ("Carlcare") | Service-centre app | The app goes away; warranty lookup is also on the website |

## Tier 3: optional apps, your choice
`android/debloat/profiles/tier3-optional.txt`, everything commented out.
- **Who it's for:** apps you may simply not use.
- **RAM gain:** little or none, since none of these was running at idle.
- **Google apps listed:** Meet, Google TV, YouTube Music, Drive, Maps, YouTube, Gmail, Calendar, Assistant Go.
- **itel apps listed:** Mobile Cloner, FM radio, Screen Recorder, Face Unlock, itel ID, Manual Guide, Landscape Display.
- **How to opt in:** uncomment the ones you want.

## Deliberately kept
| What | Why |
|---|---|
| Phone (`com.sh.smart.caller`, the default dialer), Messages, Chrome, Safety Hub (emergency) | Default role holders |
| itel launcher | Stays until the SwordOS launcher is installed and set as home |
| `com.transsion.systemupdate` | Security updates |
| Camera, AI Gallery, Clock, keyguard clock, scheduled power on/off | Everyday features |
| Unknown itel framework packages: `tranengine`, `hamal`, `succ`, `sru`, `nephilim`, `teop`, `spl`, `spld`, `resolver`, `ossettingsext`, `thub.res`, `tabe`, `microintelligence`, `com.transsion`, `com.itel` | Function unknown, and some are Settings or framework dependencies. **Not touching what can't be identified** |
| Factory/test tools: `autotest.factory`, `agingfunction`, `tranfacmode`, `reallytek.wg`, `sprd.validationtools`, fingerprint/camera calibration | Not running, so no RAM gain. Service centres need them |
| `com.android.settings.intelligence` | Hit 337 MB once on 12 Dec, but it provides Settings search. Will be watched, not disabled |
| All 24 apps you installed (Temu, Freecash, CapCut, games, …) | Yours to manage, so not part of this profile |

## Proposed procedure (after your approval)
1. Run the fixed stock baseline once more for a clean idle-RAM reference.
2. Apply Tier 1, then reboot.
3. Check calls, SMS, mobile data, Wi-Fi, Bluetooth, camera, notifications and Play Store.
4. Re-run the benchmark and compare.
5. Tier 2 one package at a time over the following days, each with the same check.
