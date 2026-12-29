#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
sdk=/opt/homebrew/share/android-commandlinetools
export PATH="$JAVA_HOME/bin:$sdk/build-tools/34.0.0:$PATH"
jar="$sdk/platforms/android-34/android.jar"
config="$HOME/Library/Application Support/Galaxy Link"
mkdir -p build
out=$(mktemp -d "$PWD/build/android.XXXXXX")
mkdir -p "$out"/{res/raw,gen,classes}
mkdir -p "$out/assets"
cp brand/HankenGrotesk.ttf brand/HankenGrotesk-OFL.txt "$out/assets/"
cp "$config/mac.der" "$out/res/raw/mac.der"
ip=$(ipconfig getifaddr en0 || true)
printf 'package local.galaxylink; final class BuildSeed { static final String HOST="%s"; }\n' "$ip" > "$out/gen/BuildSeed.java"
aapt2 compile --dir android/res -o "$out/base.zip"
aapt2 compile --dir "$out/res" -o "$out/device.zip"
aapt2 link -A "$out/assets" -I "$jar" --manifest android/AndroidManifest.xml --java "$out/gen" -o "$out/app.apk" "$out/base.zip" "$out/device.zip"
javac --release 8 -encoding UTF-8 -cp "$jar" -d "$out/classes" $(find android/src -name '*.java') "$out/gen/BuildSeed.java" "$out/gen/local/galaxylink/R.java"
mkdir -p "$out/lib/arm64-v8a"
(cd direct && GOOS=android GOARCH=arm64 CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -buildmode=pie -o "$out/lib/arm64-v8a/libgalaxyp2p.so" .)
cd "$out"
jar cf classes.jar -C classes .
d8 --min-api 30 --lib "$jar" --output . classes.jar
zip -q -0 app.apk classes.dex
zip -q app.apk lib/arm64-v8a/libgalaxyp2p.so
zipalign -p 4 app.apk aligned.apk
apksigner sign --ks "$config/signing.p12" --ks-pass "file:$config/signing.pass" --out GalaxyLink.apk aligned.apk
apksigner verify --verbose GalaxyLink.apk
cp GalaxyLink.apk ../GalaxyLink.apk
