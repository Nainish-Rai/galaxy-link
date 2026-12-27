#!/bin/bash
# Only generated buffers, dummy cameras, in-memory frame sinks and isolated state.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/webcam.XXXXXX")
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
sdk=/opt/homebrew/share/android-commandlinetools/platforms/android-34/android.jar
src=android/src/local/galaxylink
cat > "$out/Stubs.java" <<'JAVA'
package local.galaxylink;
import android.content.Context;
import org.json.JSONObject;
class Bridge {
    static boolean v2;
    static boolean enabled(Context c,String name){return false;}
    static boolean unlocked(Context c){return false;}
    static JSONObject message(String kind,Object...fields){return null;}
}
class Link {
    static boolean send(JSONObject msg){return false;}
    static class ImageRoute {
        boolean current(){return false;}
        boolean wifi(){return false;}
        boolean sendChunk(JSONObject msg,java.util.function.BooleanSupplier active) throws InterruptedException {return false;}
    }
}
class R { static class drawable { static int tile=1; } }
JAVA
javac --release 8 -encoding UTF-8 -cp "$sdk" -d "$out/sdk" "$out/Stubs.java" "$src"/{Lime,PhoneWebcam,WebcamActivity}.java
echo "Webcam camera, notification and activity bindings compiled against Android SDK 34"
# Strip just the Android notification and UI bindings for JVM execution.
sed '/^import android\./d; /^import org\.json/d; /    private static Intent intent(/,$d' "$src/PhoneWebcam.java" > "$out/PhoneWebcam.java"
cat >> "$out/PhoneWebcam.java" <<'JAVA'
    private static String intent(Context c,String id){return id;}
    private static void dismiss(Context c){}
    private static void announce(Context c,String id){}
}
JAVA
echo 'package local.galaxylink; import java.nio.ByteBuffer;' > "$out/WebcamPixels.java"
sed -n '/^final class WebcamPixels/,$p' "$src/WebcamActivity.java" >> "$out/WebcamPixels.java"
javac --release 8 -encoding UTF-8 -d "$out/host" "$out"/{PhoneWebcam,WebcamPixels}.java tests/webcam.java
java -ea -cp "$out/host" local.galaxylink.WebcamChecks
cat mac/GalaxyWebcam.swift tests/webcam.swift > "$out/WebcamChecks.swift"
swiftc -warnings-as-errors -parse-as-library mac/Lime.swift "$out/WebcamChecks.swift" -o "$out/check"
"$out/check"
