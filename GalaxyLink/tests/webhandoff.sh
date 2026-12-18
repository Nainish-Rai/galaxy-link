#!/bin/bash
# Synthetic links and inert senders only. No browser, notification, device or clipboard access.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/handoff.XXXXXX")
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
platform=/opt/homebrew/share/android-commandlinetools/platforms/android-34/android.jar
cat > "$out/Stubs.java" <<'JAVA'
package local.galaxylink;
import android.content.Context;
class R { static class drawable {static final int tile = 1;} }
class Bridge {
    static boolean enabled(Context c,String key){throw new AssertionError();}
    static boolean unlocked(Context c){throw new AssertionError();}
    static void start(Context c){throw new AssertionError();}
    static org.json.JSONObject message(String kind,Object... fields){throw new AssertionError();}
}
class Link {
    static boolean connected(){throw new AssertionError();}
    static boolean send(org.json.JSONObject message){throw new AssertionError();}
    static void retry(){throw new AssertionError();}
}
JAVA
src=android/src/local/galaxylink
javac --release 8 -encoding UTF-8 -cp "$platform" -d "$out/sdk" "$out/Stubs.java" "$src"/Lime.java "$src"/Handoff*.java
javac --release 8 -encoding UTF-8 -d "$out/host" "$src/HandoffLink.java" tests/webhandoff.java
java -cp "$out/host" local.galaxylink.WebHandoffTests
swiftc -warnings-as-errors mac/WebHandoff.swift tests/webhandoffChecks.swift -o "$out/check"
"$out/check"
