#!/usr/bin/env bash
# Run calculator regression cases on the host with the project's Android SDK.
set -euo pipefail
launcher="$(cd "$(dirname "$0")/.." && pwd)"
jar="${ANDROID_SDK:-$launcher/../../tools/android-sdk}/platforms/android-36/android.jar"
classes="$(mktemp -d)"
trap 'rm -rf "$classes"' EXIT
javac --release 17 -cp "$jar" -d "$classes" \
    "$launcher/src/os/sword/launcher/Search.java" "$launcher/tests/SearchCheck.java"
java -cp "$classes:$jar" os.sword.launcher.SearchCheck limits
