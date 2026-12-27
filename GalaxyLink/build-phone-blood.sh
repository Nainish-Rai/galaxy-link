#!/bin/bash
# Builds the Blood version of the Android app into build/blood-phone.
#
# By default it uses a throwaway signing key and Mac certificate, so the APK can be inspected but
# not installed over the paired app. To build the real one:
#   GALAXY_REAL_IDENTITY=1 bash build-phone-blood.sh
# GALAXY_HOST=<address> seeds the Mac's address in a throwaway build, for an emulator.
# GALAXY_P2P=/path/to/binary packages another mobile data helper, such as the Go one.
set -euo pipefail
cd "$(dirname "$0")"
umask 077
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
sdk=/opt/homebrew/share/android-commandlinetools
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$sdk/ndk/29.0.14206865}"
export PATH="$HOME/.blood/bin:$JAVA_HOME/bin:$sdk/build-tools/34.0.0:$PATH"
jar="$sdk/platforms/android-34/android.jar"
out="$PWD/build/blood-phone"
mkdir -p "$out"
work=$(mktemp -d "$out/work.XXXXXX")
trap 'rm -rf "$work"' EXIT

if [[ "${GALAXY_REAL_IDENTITY:-0}" == 1 ]]; then
  config="$HOME/Library/Application Support/Galaxy Link"
  host=$(ipconfig getifaddr en0 || true)
else
  config="$out/throwaway"
  host="${GALAXY_HOST:-}"
  mkdir -p "$config"
  if [[ ! -f "$config/mac.der" ]]; then
    openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 30 -subj '/CN=Throwaway' \
      -keyout "$config/mac.key" -outform der -out "$config/mac.der" 2>/dev/null
  fi
  if [[ ! -f "$config/signing.p12" ]]; then
    openssl rand -hex 32 > "$config/signing.pass"
    keytool -genkeypair -alias throwaway -keyalg RSA -keysize 3072 -validity 30 -dname 'CN=Throwaway' \
      -keystore "$config/signing.p12" -storepass:file "$config/signing.pass" 2>/dev/null
  fi
fi

mkdir -p "$work"/{res/raw,gen,classes,assets,lib/arm64-v8a}
cp brand/HankenGrotesk.ttf brand/HankenGrotesk-OFL.txt "$work/assets/"
cp "$config/mac.der" "$work/res/raw/mac.der"
printf 'package local.galaxylink; final class BuildSeed { static final String HOST="%s"; }\n' "$host" > "$work/gen/BuildSeed.java"
aapt2 compile --dir android/res -o "$work/base.zip"
aapt2 compile --dir "$work/res" -o "$work/device.zip"
aapt2 link -A "$work/assets" -I "$jar" --manifest android/AndroidManifest.xml --java "$work/gen" -o "$work/app.apk" "$work/base.zip" "$work/device.zip"
javac --release 8 -Xlint:-options -encoding UTF-8 -cp "$jar" -d "$work/classes" $(find blood/phone/java -name '*.java') "$work/gen/BuildSeed.java" "$work/gen/local/galaxylink/R.java"

(cd blood && blood build phone --emit cdylib --target android-arm64 --opt z --lto full -o "$work/lib/arm64-v8a/libgalaxy.so")
# Android 16 devices can use 16 KB pages, and an undersized segment fails to load there.
"$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf -lW "$work/lib/arm64-v8a/libgalaxy.so" |
  awk '/LOAD/ { n++; if ($NF != "0x4000") bad = 1 } END { exit bad || !n }' || { echo "libgalaxy.so is not 16 KB aligned"; exit 1; }
if [[ -n "${GALAXY_P2P:-}" ]]; then
  cp "$GALAXY_P2P" "$work/lib/arm64-v8a/libgalaxyp2p.so"
else
  bash blood/direct/build.sh android "$work/lib/arm64-v8a/libgalaxyp2p.so"
fi

cd "$work"
jar cf classes.jar -C classes .
d8 --release --min-api 30 --lib "$jar" --output . classes.jar
zip -q -0 app.apk classes.dex
zip -q app.apk lib/arm64-v8a/libgalaxy.so lib/arm64-v8a/libgalaxyp2p.so
zipalign -p 4 app.apk aligned.apk
apksigner sign --ks "$config/signing.p12" --ks-pass "file:$config/signing.pass" --out GalaxyLink.apk aligned.apk
apksigner verify GalaxyLink.apk
cp GalaxyLink.apk classes.dex lib/arm64-v8a/*.so "$out/"
ls -l "$out" | awk 'NF > 8 { print $5, $9 }'
