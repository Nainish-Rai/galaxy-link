#!/bin/bash
# Compile with the actual Android API, then exercise the same code on the JVM with
# fake notification and action objects. This test cannot call a phone or send a real intent.
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
platform=/opt/homebrew/share/android-commandlinetools/platforms/android-34/android.jar
mkdir -p build
out=$(mktemp -d "$PWD/build/calls.XXXXXX")
src=android/src/local/galaxylink/PhoneCalls.java
cat > "$out/Stub.java" <<'JAVA'
package local.galaxylink;
class Alerts extends android.service.notification.NotificationListenerService {}
class Link {
    static boolean connected(){return false;}
    static boolean send(org.json.JSONObject message){return false;}
}
class Bridge {
    static void retrySnapshot(android.content.Context c,String kind){}
    static boolean enabled(android.content.Context c,String key){return false;}
    static org.json.JSONObject message(String kind,Object... extras){return null;}
}
JAVA
javac --release 8 -cp "$platform" -d "$out/sdk" "$out/Stub.java" "$src"
sed '/^import android\./d' "$src" > "$out/PhoneCalls.java"
javac --release 8 -d "$out/jvm" "$out/PhoneCalls.java" tests/callChecks.java
java -cp "$out/jvm" local.galaxylink.CallChecks
