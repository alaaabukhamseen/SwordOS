#!/usr/bin/env bash
# Reproducible minimal Android SDK install into tools/android-sdk (no Gradle,
# no Android Studio). Packages and SHA-1s come from Google's official index
# https://dl.google.com/android/repository/repository2-3.xml (checked 2026-12-12).
# Use of these packages is subject to the Android SDK License Agreement.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SDK="$ROOT/tools/android-sdk"; DL="$(mktemp -d)"; trap 'rm -rf "$DL"' EXIT
B=https://dl.google.com/android/repository
get() { curl -fL -o "$DL/$1" "$B/$1" && echo "$2  $DL/$1" | sha1sum -c -; }
get build-tools_r36_linux.zip          b0b6376977657e8ad9b969bacf4093601da2c6fb
get platform-36_r02.zip                2c1a80dd4d9f7d0e6dd336ec603d9b5c55a6f576
get platform-tools_r37.0.3-linux.zip   e1579b288a7ae4e9bc28dedec6a154d78b3c04ed
mkdir -p "$SDK/build-tools" "$SDK/platforms"
unzip -q -o "$DL/build-tools_r36_linux.zip" -d "$SDK/build-tools"
[ -d "$SDK/build-tools/android-16" ] && rm -rf "$SDK/build-tools/36.0.0" && mv "$SDK/build-tools/android-16" "$SDK/build-tools/36.0.0"
unzip -q -o "$DL/platform-36_r02.zip" -d "$SDK/platforms"
unzip -q -o "$DL/platform-tools_r37.0.3-linux.zip" -d "$SDK"
"$SDK/build-tools/36.0.0/aapt2" version
