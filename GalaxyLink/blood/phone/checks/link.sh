#!/bin/bash
# Runs the 2.0 phone tests from ../../../tests against the production Java here and the real Blood
# library, on the Mac's JVM. Android, sockets to other machines and real data are never involved.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export PATH="$HOME/.blood/bin:$JAVA_HOME/bin:$PATH"
src="$PWD/java/local/galaxylink"
checks="$PWD/checks"
tests=$(cd "${TESTS:-../../tests}" && pwd)
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
bash checks/library.sh "$out"
run() { java -ea -Xcheck:jni -Djava.library.path="$out" -cp "$1" "local.galaxylink.$2" 2>&1 | { grep -v '^\(Warning\|WARNING\)' || true; }; }
plain() { sed '/^import android\./d' "$src/$1.java" > "$2/$1.java"; }
drop() { local e=(); for c in "$@"; do e+=(-e "/^class $c /,/^}/d"); done; sed "${e[@]}"; }

d="$out/frames"; mkdir "$d"
sed -E '/int ch = /!s/(input|overflow|current)\.read\(\)/new String(\1.read(), UTF_8)/' "$tests/FrameReaderChecks.java" |
  sed -e '/expectFailure(BoundedFrameReader/,/^    }/s/new String(input.read(), UTF_8)/input.read()/' > "$d/FrameReaderChecks.java"
javac -encoding UTF-8 -d "$d" "$src/BoundedFrameReader.java" "$d/FrameReaderChecks.java"
run "$d" FrameReaderChecks

d="$out/ble"; mkdir "$d"
plain BlePipe "$d"
javac -encoding UTF-8 -d "$d" "$d/BlePipe.java" "$src/Core.java" "$tests/BlePower.java" "$checks/BleSignal.java"
run "$d" BlePower
run "$d" BleSignal

d="$out/mobile"; mkdir "$d"
# The same edits as tests/mobile.sh: no services, keys or subprocess.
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
' "$src/MobilePipe.java" > "$d/MobilePipe.java"
javac -encoding UTF-8 -d "$d" "$d/MobilePipe.java" "$src/Core.java" "$tests/mobileChecks.java"
run "$d" MobileChecks

d="$out/route"; mkdir "$d"
{ sed -n '/private static Channel channel()/,/^    static String status()/p' "$src/Link.java" | sed '$d'
  sed -n '/private volatile boolean hadWiFi;/,/^    private void session(/p' "$src/Link.java" | sed '/MAIN.post/d; $d'
} > "$d/production"
sed -e "/PRODUCTION/r $d/production" checks/RouteChecks.java > "$d/Link.java"
javac -encoding UTF-8 -d "$d" "$d/Link.java" "$src/Core.java"
run "$d" Link

d="$out/discovery"; mkdir "$d"
sed -n '/private final class Discovery /,/^    @Override public void run()/p' "$src/Link.java" |
  sed 's/android\.util\.Log/Log/; $d' > "$d/production"
sed -e "/PRODUCTION/r $d/production" checks/DiscoveryChecks.java > "$d/Link.java"
javac -encoding UTF-8 -d "$d" "$d/Link.java"
run "$d" Link

d="$out/reply"; mkdir "$d"
plain Alerts "$d"; plain AlertActions "$d"
drop JSONObject Bridge Link < "$tests/replyChecks.java" | sed 's/"redacted"/"password: x"/' > "$d/replyChecks.java"
javac -encoding UTF-8 -d "$d" "$d"/*.java "$src/Core.java" "$checks"/{LinkFakes,ReplyFakes}.java "$tests"/{replyPayload,dismissChecks}.java
run "$d" ReplyChecks
run "$d" DismissChecks

d="$out/status"; mkdir "$d"
sed '/^import android\./d; /    static void probed(/,$d' "$src/Bridge.java" > "$d/Bridge.java"
sed '/^import android\./d; /    public void onNotificationPosted(/,$d' "$src/Alerts.java" > "$d/Alerts.java"
for name in Alerts Bridge; do echo '}' >> "$d/$name.java"; done
sed '/^class PhoneReplies /d; /^class PhoneDismiss /d' "$tests/statusEvents.java" | drop JSONObject Link |
  sed -e 's/PhoneDismiss\./AlertActions./g' \
      -e 's/"remove"/"alerts"/; s/"dismissRefresh"/"alerts"/' > "$d/statusEvents.java"
javac -encoding UTF-8 -d "$d" "$d"/*.java "$src/Core.java" "$checks"/{LinkFakes,StatusFakes}.java
run "$d" StatusEvents
