#!/bin/bash
# Android APIs are compilation-only. All runtime streams, hashes and peers are synthetic.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/drop-tests.XXXXXX")
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
sdk=/opt/homebrew/share/android-commandlinetools/platforms/android-34/android.jar
src=android/src/local/galaxylink
cat > "$out/Api.java" <<'JAVA'
package local.galaxylink;
import android.content.Context;
import org.json.JSONObject;
class Main extends android.app.Activity {}
class R { static class drawable { static final int tile=1; } }
class Bridge {
    static boolean continuity,v2;
    static boolean enabled(Context c,String key) { return true; }
    static boolean unlocked(Context c) { return true; }
    static void start(Context c) {}
    static JSONObject message(String kind,Object... fields) { return null; }
}
class Link {
    static Object sessionKey(){return null;}
    static void retry() {}
    static String status() { return ""; }
    static boolean send(JSONObject frame) { return true; }
    static boolean connected(){return true;}
    static class ImageRoute {
        boolean sendChunk(JSONObject m,java.util.function.BooleanSupplier active) throws InterruptedException { return true; }
        boolean current() { return true; }
        boolean bluetooth() { return false; }
    }
}
JAVA
javac --release 8 -encoding UTF-8 -cp "$sdk" -d "$out/sdk" "$out/Api.java" "$src"/{Lime,DropProtocol,DropShare,UniversalDrop,PhonePhotos,PhotoActivity,PhotoRequests,PhotoOutput}.java
echo "Android transfer, share activity and MediaStore bindings compiled against SDK 34"
sed '/^import org.json.JSONObject;/d' "$src/DropProtocol.java" > "$out/DropProtocol.java"
# Replace Android surfaces with inert UI stand-ins and fake storage for the host.
sed '/^import android\./d; /^import org.json.JSONObject;/d; /    static void pick(/,/^    }/d; /    static void reveal(/,$d' \
    "$src/UniversalDrop.java" > "$out/UniversalDrop.java"
echo '    private static void notifyReceived(Context app,boolean document) {} }' >> "$out/UniversalDrop.java"
javac --release 8 -encoding UTF-8 -d "$out/classes" "$out"/{DropProtocol,UniversalDrop}.java "$src/PhotoRequests.java" tests/drop-phone/*.java
java -ea -cp "$out/classes" local.galaxylink.DropTests
java -ea -cp "$out/classes" local.galaxylink.StoreChecks
java -ea -cp "$out/classes" local.galaxylink.PhotoChecks
