#!/bin/bash
# Run against Android's real JSONObject and monotonic clock with inert sinks only.
set -euo pipefail
cd "$(dirname "$0")/.."
[[ "$(adb -d shell getprop ro.product.model)" == "SM-S931B" ]]
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
sdk=/opt/homebrew/share/android-commandlinetools
export PATH="$JAVA_HOME/bin:$sdk/build-tools/34.0.0:$PATH"
platform="$sdk/platforms/android-34/android.jar"
mkdir -p build
out=$(mktemp -d "$PWD/build/commands.XXXXXX")
mkdir "$out/classes"
javac --release 8 -cp "$platform" -d "$out/classes" android/src/local/galaxylink/PhoneCommands.java tests/CommandChecks.java
jar cf "$out/classes.jar" -C "$out/classes" .
d8 --min-api 30 --lib "$platform" --output "$out" "$out/classes.jar"
tmp=$(adb -d shell mktemp -d /data/local/tmp/galaxylink-control.XXXXXXXX)
[[ "$tmp" =~ ^/data/local/tmp/galaxylink-control\.[A-Za-z0-9]+$ ]]
trap 'adb -d shell "rm -f $tmp/classes.dex && rmdir $tmp"' EXIT
adb -d push "$out/classes.dex" "$tmp/classes.dex"
adb -d shell "chmod 400 $tmp/classes.dex && CLASSPATH=$tmp/classes.dex app_process /system/bin local.galaxylink.CommandChecks"
