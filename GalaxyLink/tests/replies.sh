#!/bin/bash
# In-memory test doubles. PHONE_REPLIES=1 uses the real Android RemoteInput
# format on the paired phone. Both modes keep PendingIntent entirely fake.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/replies.XXXXXX")
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
platform=/opt/homebrew/share/android-commandlinetools/platforms/android-34/android.jar
cat > "$out/Stub.java" <<'JAVA'
package local.galaxylink;
import android.content.Context;
import android.service.notification.StatusBarNotification;
import org.json.JSONObject;
class Bridge {
    static boolean continuity,listening;
    static void start(Context c){}
    static void stateChanged(Context c){}
    static boolean enabled(Context c,String name){return false;}
    static String digest(String s){return s;}
    static boolean allowed(String s){return false;}
    static JSONObject message(String kind,Object...fields){return null;}
}
class Link {
    static Object sessionKey(){return null;}
    static boolean connected(){return false;}
    static boolean send(JSONObject m){return false;}
}
class PhoneMedia {static void start(Alerts a){} static void stop(){}}
class PhoneFinder {static void stop(Context c){}}
class PhoneCalls {
    static void start(Alerts a){}
    static void stop(){}
    static void posted(StatusBarNotification n){}
    static void removed(StatusBarNotification n){}
}
JAVA
src=android/src/local/galaxylink
javac --release 8 -cp "$platform" -d "$out/sdk" "$out/Stub.java" "$src/PhoneReplies.java" "$src/Alerts.java"
for name in Alerts PhoneReplies; do
    sed '/^import android\./d; /^import org\.json\./d; s/android\.os\.Process/Process/g' "$src/$name.java" > "$out/$name.java"
done
javac --release 8 -d "$out/jvm" "$out/PhoneReplies.java" "$out/Alerts.java" tests/replyChecks.java tests/replyPayload.java
java -cp "$out/jvm" local.galaxylink.ReplyChecks
swiftc -O -warnings-as-errors mac/NotificationReplies.swift tests/replies.swift -o "$out/reply-tests"
"$out/reply-tests"
if [[ "${PHONE_REPLIES:-0}" != 1 ]]; then exit 0; fi
[[ "$(adb -d shell getprop ro.product.model)" == "SM-S931B" ]]
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export PATH="/opt/homebrew/share/android-commandlinetools/build-tools/34.0.0:$PATH"
mkdir "$out/device" "$out/classes"
for source in "$out/Alerts.java" "$out/PhoneReplies.java" tests/replyChecks.java; do
    # Retain the isolated listener, fabricated notifications and inert
    # PendingIntent sink. Replace only the three payload format doubles.
    {
        echo 'package local.galaxylink;'
        echo 'import android.os.Bundle; import android.content.Intent; import android.app.RemoteInput;'
        sed '/^package /d' "$source"
    } > "$out/device/${source##*/}"
done
javac --release 8 -encoding UTF-8 -cp "$platform" -d "$out/classes" "$out/device/"*.java "$src/HandoffLink.java" tests/webhandoff.java
jar cf "$out/classes.jar" -C "$out/classes" .
d8 --min-api 30 --lib "$platform" --output "$out/device" "$out/classes.jar"
tmp=$(adb -d shell mktemp -d /data/local/tmp/galaxylink-replies.XXXXXXXX)
[[ "$tmp" =~ ^/data/local/tmp/galaxylink-replies\.[A-Za-z0-9]+$ ]]
trap 'adb -d shell "rm -f $tmp/classes.dex && rmdir $tmp"' EXIT
adb -d push "$out/device/classes.dex" "$tmp/classes.dex"
adb -d shell "chmod 400 $tmp/classes.dex"
for test in ReplyChecks WebHandoffTests; do
    adb -d shell "CLASSPATH=$tmp/classes.dex app_process /system/bin local.galaxylink.$test"
done
