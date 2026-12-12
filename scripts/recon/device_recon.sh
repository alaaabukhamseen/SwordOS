#!/usr/bin/env bash
# SwordOS — Phase 1 device reconnaissance (READ-ONLY).
#
# Every command here only reads state from the phone. Nothing is written to,
# installed on, rebooted, or changed on the device. Commands that need root
# simply fail with "Permission denied" and the failure is recorded.
#
# Usage: scripts/recon/device_recon.sh [-s SERIAL]
# Env:   ADB=/path/to/adb (default: adb on PATH)
set -uo pipefail

ADB="${ADB:-adb}"
SERIAL_ARGS=()
if [[ "${1:-}" == "-s" && -n "${2:-}" ]]; then SERIAL_ARGS=(-s "$2"); fi

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
a() { "$ADB" "${SERIAL_ARGS[@]}" "$@"; }

state="$(a get-state 2>&1)"
if [[ "$state" != "device" ]]; then
  echo "ADB device not ready (state: $state). Enable USB debugging and accept the RSA prompt." >&2
  exit 1
fi

serial="$(a get-serialno | tr -d '\r')"
ts="$(date +%Y%m%d-%H%M%S)"
OUT="$ROOT/device/recon/${ts}-${serial}"
mkdir -p "$OUT"
echo "Writing recon to $OUT"

# run NAME "shell command"   -> $OUT/NAME.txt  (stdout+stderr, exit code recorded)
run() {
  local name="$1"; shift
  local f="$OUT/$name.txt"
  { echo "# \$ adb shell $*"; echo; } > "$f"
  a shell "$@" >> "$f" 2>&1
  echo -e "\n# exit=$?" >> "$f"
}

# ---- identity / build ------------------------------------------------------
run getprop            'getprop'
run build_prop_paths   'ls -l /system/build.prop /vendor/build.prop /product/etc/build.prop /odm/etc/build.prop /system_ext/etc/build.prop 2>&1'
run uname              'uname -a'
run proc_version       'cat /proc/version'
run selinux            'getenforce'
run features           'pm list features'
run libraries          'pm list libraries'

# ---- cpu / soc / gpu -------------------------------------------------------
run cpuinfo            'cat /proc/cpuinfo'
run cpu_topology       'for c in /sys/devices/system/cpu/cpu[0-9]*; do echo "== $c"; cat $c/topology/cluster_id $c/topology/physical_package_id $c/cpu_capacity 2>&1; done'
run cpufreq            'for p in /sys/devices/system/cpu/cpufreq/policy*; do echo "== $p"; for f in related_cpus scaling_governor scaling_available_governors cpuinfo_min_freq cpuinfo_max_freq scaling_min_freq scaling_max_freq scaling_available_frequencies; do printf "%s: " $f; cat $p/$f 2>&1; done; done'
run soc_sysfs           'for f in /sys/devices/soc0/*; do printf "%s: " $f; cat $f 2>&1 | head -1; done; cat /proc/device-tree/model 2>&1; echo; cat /proc/device-tree/compatible 2>&1 | tr "\0" "\n"'
run gpu_surfaceflinger 'dumpsys SurfaceFlinger | head -80'
run gpu_sysfs          'ls -l /sys/class/devfreq/ 2>&1; for d in /sys/class/devfreq/*; do echo "== $d"; cat $d/governor $d/available_frequencies $d/cur_freq $d/max_freq 2>&1; done'
run gles_libs          'ls -l /vendor/lib64/egl /vendor/lib/egl /vendor/lib64/hw 2>&1'
run vulkan             'ls -l /vendor/lib64/hw/vulkan* /vendor/lib/hw/vulkan* 2>&1; getprop ro.hardware.vulkan; getprop ro.hardware.egl'

# ---- memory ----------------------------------------------------------------
run meminfo            'cat /proc/meminfo'
run dumpsys_meminfo    'dumpsys meminfo'
run zram               'for z in /sys/block/zram*; do echo "== $z"; for f in disksize comp_algorithm mm_stat max_comp_streams backing_dev writeback_limit_enable; do printf "%s: " $f; cat $z/$f 2>&1; done; done; cat /proc/swaps'
run vm_sysctl          'for f in swappiness vfs_cache_pressure min_free_kbytes watermark_scale_factor extra_free_kbytes page-cluster; do printf "%s: " $f; cat /proc/sys/vm/$f 2>&1; done'
run lmkd               'getprop | grep -iE "lmk|low_ram|config.low_ram|swap|zram|mem|extmem|ram_expand"'
run psi                'cat /proc/pressure/memory /proc/pressure/cpu /proc/pressure/io 2>&1'

# ---- storage / partitions / boot ------------------------------------------
run df                 'df -h'
run mounts             'cat /proc/mounts'
run block_byname       'ls -l /dev/block/by-name 2>&1; ls -l /dev/block/platform/*/*/by-name 2>&1; ls -l /dev/block/platform/*/by-name 2>&1'
run partitions         'cat /proc/partitions'
run block_queue        'for b in /sys/block/mmcblk0 /sys/block/sda /sys/block/sdc; do [ -d $b ] || continue; echo "== $b"; for f in queue/scheduler queue/read_ahead_kb queue/rotational queue/nr_requests device/type device/name device/manfid device/model; do printf "%s: " $f; cat $b/$f 2>&1; done; done'
run boot_state         'for p in ro.boot.flash.locked ro.boot.verifiedbootstate ro.boot.vbmeta.device_state ro.boot.veritymode ro.boot.warranty_bit sys.oem_unlock_allowed ro.oem_unlock_supported ro.boot.slot_suffix ro.build.ab_update ro.boot.dynamic_partitions ro.virtual_ab.enabled ro.virtual_ab.compression.enabled ro.treble.enabled ro.vndk.version ro.vendor.build.version.sdk ro.product.first_api_level ro.board.first_api_level ro.board.api_level ro.boot.hardware ro.boot.bootloader ro.bootloader ro.boot.mode ro.crypto.state ro.crypto.type ro.frp.pst ro.boot.avb_version ro.kernel.version ro.product.cpu.abilist ro.product.cpu.abilist32 ro.product.cpu.abilist64 ro.config.low_ram ro.boot.super_partition; do printf "%s=%s\n" $p "$(getprop $p)"; done'
run kernel_cmdline     'cat /proc/cmdline'
run kernel_config      'ls -l /proc/config.gz 2>&1; zcat /proc/config.gz 2>&1 | head -5'
run kernel_modules     'lsmod 2>&1; cat /proc/modules 2>&1 | head -200; ls /vendor/lib/modules /vendor_dlkm/lib/modules /system_dlkm/lib/modules 2>&1'
run kernel_fs          'cat /proc/filesystems'
run cgroups            'cat /proc/cgroups 2>&1; mount | grep -E "cgroup|bpf"'
run namespaces         'ls -l /proc/self/ns'
run vintf              'cat /vendor/etc/vintf/manifest.xml 2>&1; ls /vendor/etc/vintf/manifest 2>&1'
run hals               'lshal 2>&1 | head -200; service list 2>&1'
run init_rc            'ls -l /vendor/etc/init /system/etc/init 2>&1'
run page_size          'getconf PAGE_SIZE'

# ---- hardware features -----------------------------------------------------
run battery            'dumpsys battery'
run thermal            'for z in /sys/class/thermal/thermal_zone*; do printf "%s %s %s\n" $z "$(cat $z/type 2>&1)" "$(cat $z/temp 2>&1)"; done; dumpsys thermalservice 2>&1 | head -60'
run sensors            'dumpsys sensorservice 2>&1 | head -120'
run display            'dumpsys display 2>&1 | grep -iE "mDisplayInfos|DisplayDeviceInfo|refresh|density|PhysicalDisplayInfo" | head -40; wm size; wm density'
run camera             'dumpsys media.camera 2>&1 | head -80'
run telephony          'getprop | grep -iE "gsm|ril|radio|modem|sim|baseband"'
run wifi_bt            'dumpsys wifi 2>&1 | head -30; dumpsys bluetooth_manager 2>&1 | head -30'
run audio              'dumpsys media.audio_flinger 2>&1 | head -50'
run input              'getevent -pl 2>&1 | head -120'

# ---- software / runtime baseline -------------------------------------------
run packages_all       'pm list packages -f -U'
run packages_system    'pm list packages -s'
run packages_3p        'pm list packages -3'
run packages_disabled  'pm list packages -d'
run gms                'dumpsys package com.google.android.gms 2>&1 | grep -E "versionName|versionCode|codePath" | head; dumpsys package com.android.vending 2>&1 | grep -E "versionName|codePath" | head'
run ps                 'ps -A -o PID,PPID,USER,RSS,VSZ,NAME'
run top                'top -b -n 1 -m 40'
run services_running   'dumpsys activity services 2>&1 | grep -E "ServiceRecord" | head -200'
run uptime             'uptime; cat /proc/uptime'
run boot_time          'getprop | grep -E "boottime|boot_completed|sys.boot"'

echo "Done. Files: $(ls "$OUT" | wc -l)"
echo "$OUT"
