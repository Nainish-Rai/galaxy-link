#!/bin/bash
# Exercise the real BLE worker using a fake radio and local sockets only.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/ble-power.XXXXXX")
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
sdk=/opt/homebrew/share/android-commandlinetools/platforms/android-34/android.jar
src=android/src/local/galaxylink/BlePipe.java
javac --release 8 -cp "$sdk" -d "$out/sdk" "$src"
sed '/^import android\./d' "$src" > "$out/BlePipe.java"
javac --release 8 -d "$out/host" "$out/BlePipe.java" tests/BlePower.java
java -ea -cp "$out/host" local.galaxylink.BlePower
