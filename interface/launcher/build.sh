#!/usr/bin/env bash
# Reproducible SwordOS launcher build: aapt2 + javac + d8 + zipalign + apksigner.
# No Gradle, no AndroidX. Output: builds/launcher/SwordLauncher.apk
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
SDK="${ANDROID_SDK:-$ROOT/tools/android-sdk}"
BT="$SDK/build-tools/36.0.0"
JAR="$SDK/platforms/android-36/android.jar"
OUT="$ROOT/builds/launcher"
KS="${SWORD_KEYSTORE:-$ROOT/builds/keys/swordos-dev.jks}"

# Build in a Linux tmpfs dir: NTFS + many small files is slow and drops exec bits.
W="$(mktemp -d)"; trap 'rm -rf "$W"' EXIT
mkdir -p "$W"/{res,gen,classes,dex} "$OUT"

"$BT/aapt2" compile --dir "$HERE/res" -o "$W/res/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest "$HERE/AndroidManifest.xml" \
    --java "$W/gen" --min-sdk-version 34 --target-sdk-version 35 \
    --version-code 4 --version-name 0.3.0 \
    -o "$W/unsigned.apk" "$W/res/res.zip"

find "$HERE/src" "$W/gen" -name '*.java' | sed 's/.*/"&"/' > "$W/sources.txt"
javac -Xlint:-options --release 17 -classpath "$JAR" -d "$W/classes" @"$W/sources.txt"
"$BT/d8" --release --min-api 34 --lib "$JAR" --output "$W/dex" $(find "$W/classes" -name '*.class')

cp "$W/unsigned.apk" "$W/app.apk"
(cd "$W/dex" && zip -q -j "$W/app.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$W/app.apk" "$W/aligned.apk"

if [[ ! -f "$KS" ]]; then
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -keystore "$KS" -storepass swordos-dev -keypass swordos-dev \
    -alias swordos -keyalg RSA -keysize 3072 -validity 10000 \
    -dname "CN=SwordOS development" >/dev/null 2>&1
  echo "created development signing key: $KS"
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:swordos-dev --ks-key-alias swordos \
    --out "$OUT/SwordLauncher.apk" "$W/aligned.apk"
"$BT/apksigner" verify --print-certs "$OUT/SwordLauncher.apk" | head -2
ls -l "$OUT/SwordLauncher.apk"
sha256sum "$OUT/SwordLauncher.apk" | tee "$OUT/SwordLauncher.apk.sha256"
