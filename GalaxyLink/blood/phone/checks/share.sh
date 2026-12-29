#!/bin/bash
# Runs the sharing classes against the real Blood library on the Mac's JVM. Streams, storage, links
# and cameras are synthetic. home.sh draws the screens.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export PATH="$HOME/.blood/bin:$JAVA_HOME/bin:$PATH"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
printf '#!/bin/sh\nexec /usr/bin/clang -I"%s/include" -I"%s/include/darwin" "$@"\n' "$JAVA_HOME" "$JAVA_HOME" > "$out/clang"
chmod +x "$out/clang"
(cd "${WORKSPACE:-..}" && BLOOD_CC="$out/clang" blood build phone --emit cdylib --opt z -o "$out/libgalaxy.dylib")
src=java/local/galaxylink
# Replace Android surfaces with inert stand-ins, as tests/drop-phone.sh does for the Java app.
mkdir -p "$out"/{drop,webcam}
sed '/^import android\./d; /    static void pick(/,/^    }/d; /    static void reveal(/,$d' "$src/UniversalDrop.java" > "$out/drop/UniversalDrop.java"
echo '    private static void notifyReceived(Context app,boolean document) {} }' >> "$out/drop/UniversalDrop.java"
javac -encoding UTF-8 -d "$out/a" "$src"/{Core,CoreShare,DropProtocol}.java "$out/drop/UniversalDrop.java" checks/share/{JSONObject,DropTests,StoreChecks,PhotoChecks}.java
sed '/^import android\./d; /    private static Intent intent(/,$d' "$src/PhoneWebcam.java" > "$out/webcam/PhoneWebcam.java"
cat >> "$out/webcam/PhoneWebcam.java" <<'JAVA'
    private static String intent(Context c,String id){return id;}
    private static void dismiss(Context c){}
    private static void announce(Context c,String id){}
}
JAVA
echo 'package local.galaxylink; import java.nio.ByteBuffer;' > "$out/webcam/WebcamPixels.java"
sed -n '/^final class WebcamPixels/,$p' "$src/WebcamActivity.java" >> "$out/webcam/WebcamPixels.java"
javac -encoding UTF-8 -d "$out/b" "$src"/{Core,CoreShare}.java "$out"/webcam/*.java checks/share/{JSONObject,WebcamChecks}.java
javac -encoding UTF-8 -d "$out/c" "$src"/{Core,CoreShare,HandoffLink}.java checks/share/LinkChecks.java
for test in a:DropTests a:StoreChecks a:PhotoChecks b:WebcamChecks c:LinkChecks; do
  java -ea -Xcheck:jni -Djava.library.path="$out" -cp "$out/${test%%:*}" "local.galaxylink.${test#*:}"
done
