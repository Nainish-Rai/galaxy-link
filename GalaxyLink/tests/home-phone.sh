#!/bin/bash
# Build isolated native views with a fake controller. PHONE_UI=1 renders them
# offscreen on the connected test phone, without opening or installing any app.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
sdk=/opt/homebrew/share/android-commandlinetools
export PATH="$JAVA_HOME/bin:$sdk/build-tools/34.0.0:$PATH"
jar="$sdk/platforms/android-34/android.jar"
mkdir -p build
out=$(mktemp -d "$PWD/build/home.XXXXXX")
mkdir -p "$out"/{classes,assets}
cp brand/HankenGrotesk.ttf "$out/assets/"
cat > "$out/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="local.galaxylink.fixture">
    <uses-sdk android:minSdkVersion="33"/>
    <application android:supportsRtl="true"/>
</manifest>
XML
aapt2 link -A "$out/assets" -I "$jar" --manifest "$out/AndroidManifest.xml" -o "$out/ui.apk"
javac --release 8 -encoding UTF-8 -cp "$jar" -d "$out/classes" \
    android/src/local/galaxylink/{Lime,GalaxyHome,HomeGlyph}.java tests/{LimeDialogs,HomePreview}.java
jar cf "$out/classes.jar" -C "$out/classes" .
d8 --min-api 33 --lib "$jar" --output "$out" "$out/classes.jar"
echo "Native home and settings fixture compiled in $out"
if [[ "${PHONE_UI:-0}" == 1 ]]; then
    [[ "$(adb -d shell getprop ro.product.model)" == "SM-S931B" ]]
    tmp=$(adb -d shell mktemp -d /data/local/tmp/galaxylink-home.XXXXXXXX)
    [[ "$tmp" =~ ^/data/local/tmp/galaxylink-home\.[A-Za-z0-9]+$ ]]
    trap 'adb -d shell "rm -f $tmp/classes.dex $tmp/ui.apk && rmdir $tmp"' EXIT
    adb -d push "$out/classes.dex" "$out/ui.apk" "$tmp/"
    adb -d shell "chmod 400 $tmp/classes.dex $tmp/ui.apk"
    for mode in connected dark offline incoming settings large dialog; do
        adb -d exec-out "CLASSPATH=$tmp/classes.dex app_process /system/bin local.galaxylink.HomePreview $tmp/ui.apk $mode" > "$out/$mode.bin"
        # Some Android builds emit a file descriptor message ahead of binary stdout.
        perl -0777 -ne 'm/(\x89PNG\r\n\x1a\n.*?IEND....)/s or die "No preview\n"; print $1' "$out/$mode.bin" > "$out/$mode.png"
        file "$out/$mode.png"
    done
fi
