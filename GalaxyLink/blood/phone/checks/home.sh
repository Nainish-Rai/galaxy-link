#!/bin/bash
# Draws the home and settings screens of the 2.0 Java app and of this one with Robolectric, and
# requires identical pixels. Nothing is installed.
# Usage: home.sh CLASSPATH_FILE ANDROID_JAR_DIR OUTPUT
#   CLASSPATH_FILE lists the jars of org.robolectric:robolectric:4.14.1 and junit:4.13.2, plus
#   classes.jar from the androidx.test:monitor:1.7.2 and androidx.tracing:tracing:1.1.0 AARs.
#   ANDROID_JAR_DIR holds org.robolectric:android-all-instrumented 14-robolectric-10818077-i7 and
#   15-robolectric-12650502-i7.
set -euo pipefail
classpath=$(paste -sd: "$1"); jars=$2; shots=$3
cd "$(dirname "$0")/../../.."
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
sdk=/opt/homebrew/share/android-commandlinetools
export PATH="$HOME/.blood/bin:$JAVA_HOME/bin:$sdk/build-tools/34.0.0:$PATH"
jar="$sdk/platforms/android-34/android.jar"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
printf '#!/bin/sh\nexec /usr/bin/clang -I"%s/include" -I"%s/include/darwin" "$@"\n' "$JAVA_HOME" "$JAVA_HOME" > "$out/clang"
chmod +x "$out/clang"
(cd "${WORKSPACE:-blood}" && BLOOD_CC="$out/clang" blood build phone --emit cdylib --opt z -o "$out/libgalaxy.dylib")
mkdir -p "$out/assets" "$out/config/com/android/tools" "$shots"/{java,blood}
cp brand/HankenGrotesk.ttf "$out/assets/"
echo '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="local.galaxylink"><uses-sdk android:minSdkVersion="30" android:targetSdkVersion="34"/><application android:supportsRtl="true"/></manifest>' > "$out/AndroidManifest.xml"
aapt2 link -A "$out/assets" -I "$jar" --manifest "$out/AndroidManifest.xml" -o "$out/ui.apk"
printf 'android_merged_manifest=%s\nandroid_merged_assets=%s\nandroid_resource_apk=%s\nandroid_custom_package=local.galaxylink\n' \
  "$out/AndroidManifest.xml" "$out/assets" "$out/ui.apk" > "$out/config/com/android/tools/test_config.properties"
run() { # name, sources
  name=$1; shift
  javac -nowarn -encoding UTF-8 -cp "$jar:$classpath" -d "$out/$name" "$@" tests/LimeDialogs.java blood/phone/checks/share/HomeChecks.java 2>&1 | grep -v '^Note' || true
  java -Drobolectric.offline=true -Drobolectric.dependency.dir="$jars" -Djava.library.path="$out" -Dshots="$shots/$name" \
    -cp "$out/$name:$out/config:$classpath:$jar" org.junit.runner.JUnitCore local.galaxylink.HomeChecks > "$out/$name.log" 2>&1 || { head -40 "$out/$name.log"; exit 1; }
  grep '^OK' "$out/$name.log"
}
old=android/src/local/galaxylink new=blood/phone/java/local/galaxylink
run java "$old"/{Lime,GalaxyHome,HomeGlyph}.java
run blood "$new"/{Lime,GalaxyHome,HomeGlyph,Core,CoreShare}.java
count=0
for a in "$shots"/java/*.png; do
  cmp "$a" "$shots/blood/$(basename "$a")"
  count=$((count + 1))
done
[[ $count -ge 48 ]] || { echo "Only $count screens drawn"; exit 1; }
echo "$count screens are pixel for pixel the same as 2.0"
