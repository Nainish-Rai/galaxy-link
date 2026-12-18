#!/bin/bash
# Synthetic fixtures only. No test accesses the system clipboards.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/images.XXXXXX")
swiftc -warnings-as-errors mac/ClipboardImage.swift tests/ClipboardImageTests.swift -o "$out/image-tests"
"$out/image-tests"
if [[ "${PHONE_IMAGES:-0}" != 1 ]]; then exit 0; fi
[[ "$(adb -d shell getprop ro.product.model)" == "SM-S931B" ]]
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
sdk=/opt/homebrew/share/android-commandlinetools
export PATH="$JAVA_HOME/bin:$sdk/build-tools/34.0.0:$PATH"
platform="$sdk/platforms/android-34/android.jar"
mkdir "$out/classes"
javac --release 8 -encoding UTF-8 -cp "$platform" -d "$out/classes" android/src/local/galaxylink/{ImageCodec,CopyEvents,SharedPhoto}.java tests/ImageCodecTests.java
jar cf "$out/classes.jar" -C "$out/classes" .
d8 --min-api 30 --lib "$platform" --output "$out" "$out/classes.jar"
tmp=$(adb -d shell mktemp -d /data/local/tmp/galaxylink-image.XXXXXXXX)
[[ "$tmp" =~ ^/data/local/tmp/galaxylink-image\.[A-Za-z0-9]+$ ]]
trap 'adb -d shell "rm -f $tmp/classes.dex && rmdir $tmp"' EXIT
adb -d push "$out/classes.dex" "$tmp/classes.dex"
adb -d shell "chmod 400 $tmp/classes.dex && CLASSPATH=$tmp/classes.dex app_process /system/bin local.galaxylink.ImageCodecTests"
