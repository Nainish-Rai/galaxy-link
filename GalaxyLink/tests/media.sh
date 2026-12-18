#!/bin/bash
# Exercise the production controller with fake player sessions on the host.
# Never use real media, personal metadata, or a live device.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/media.XXXXXX")
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
sdk=/opt/homebrew/share/android-commandlinetools/platforms/android-34/android.jar
media=android/src/local/galaxylink/PhoneMedia.java
cat > "$out/Api.java" <<'JAVA'
package local.galaxylink;
import android.content.Context;
import org.json.JSONObject;
class Alerts extends android.service.notification.NotificationListenerService {}
class Bridge {
    static void retrySnapshot(Context c,String kind){}
    static boolean enabled(Context c, String key) { return true; }
    static JSONObject message(String kind, Object... fields) { return null; }
    static boolean allowed(String text) { return true; }
    static String digest(String text) { return text; }
}
class Link {
    static boolean connected() { return true; }
    static boolean send(JSONObject json) { return true; }
}
JAVA
javac --release 8 -encoding UTF-8 -cp "$sdk" -d "$out/sdk" "$out/Api.java" "$media"
echo "Android media controller compiled against SDK 34"
sed '/^import android\./d; /^import org.json.JSONObject;/d' "$media" > "$out/PhoneMedia.java"
cp tests/media/MediaTests.java "$out/MediaTests.java"
javac --release 8 -encoding UTF-8 -d "$out/classes" "$out/PhoneMedia.java" "$out/MediaTests.java"
java -ea -cp "$out/classes" local.galaxylink.MediaTests
