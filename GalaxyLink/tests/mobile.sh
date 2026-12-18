#!/bin/bash
# Exercise the mobile supervisor with no device, network, keystore or real subprocess.
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
platform=/opt/homebrew/share/android-commandlinetools/platforms/android-34/android.jar
mkdir -p build
out=$(mktemp -d "$PWD/build/mobile.XXXXXX")
src=android/src/local/galaxylink/MobilePipe.java
cat > "$out/Stub.java" <<'JAVA'
package local.galaxylink;
class Bridge {static boolean enabled(android.content.Context c,String key) {return true;}}
class R {static class raw {static int mac;}}
JAVA
javac --release 8 -cp "$platform" -d "$out/sdk" "$out/Stub.java" "$src"
# Keep run(), eligibility, timeouts, cancellation and child status parsing intact.
# Replace only Android services, key operations and spawning the network worker.
sed '
    /^import android\./d
    /^import org\.json\./d
    /^import java\.util\.concurrent\.ArrayBlockingQueue;/d
    /private static synchronized PrivateKey provision/,/^    private boolean enabled()/c\
    private static PrivateKey provision(Context app) { return MobileChecks.key; }\
    private boolean enabled() {
    /private JSONArray addresses/,/^    private final class Attempt/c\
    private final class Attempt implements Runnable {
    /        void check()/,/        private void readState()/c\
        public void run() { child = MobileChecks.connect(this::readState); direct = MobileChecks.direct; }\
        private void readState() {
    s/new Thread(current, "GalaxyLink-Direct").start();/current.run();/
' "$src" > "$out/MobilePipe.java"
javac --release 8 -d "$out/jvm" "$out/MobilePipe.java" tests/mobileChecks.java
java -cp "$out/jvm" local.galaxylink.MobileChecks
