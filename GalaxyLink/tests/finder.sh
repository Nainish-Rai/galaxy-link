#!/bin/bash
# Validate the production session guards and finite alarm signals without a live device.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/finder.XXXXXX")
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
platform=/opt/homebrew/share/android-commandlinetools/platforms/android-34/android.jar
cat > "$out/FinderTest.java" <<'JAVA'
package local.galaxylink;
import android.content.Context;
import static android.app.NotificationManager.*;
import static android.media.AudioManager.*;
import java.util.UUID;
import java.util.Arrays;
import static local.galaxylink.PhoneFinder.*;

class R { static class drawable { static final int tile = 1; } }
class Bridge {
    static boolean enabled(Context c, String key) { throw new AssertionError(); }
    static Object message(String kind, Object... fields) { throw new AssertionError(); }
}
class Link {
    static boolean connected() { throw new AssertionError(); }
    static boolean send(Object msg) { throw new AssertionError(); }
}
class FinderTest {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        String first = UUID.randomUUID().toString(), second = UUID.randomUUID().toString();
        check(validate("ring", first, true, null, "") == null);
        check(validate("ring", first, false, null, "") != null);
        check(validate("ring", second, true, first, first) != null);
        check(validate("ring", first, true, first, first) != null);
        check(validate("ring", first, true, null, first) != null);
        check(validate("ring", second, true, null, first) == null);
        check(validate("stopRing", first, true, second, second) != null);
        check(validate("stopRing", second, true, null, second) != null);
        check(validate("stopRing", second, false, second, second) == null);
        check(validate("stopRing", first, true, first, first) == null);
        check(validate("unexpected", first, true, null, "") != null);
        check(validate("ring", null, true, null, "") != null);
        check(validate("ring", "invalid", true, null, "") != null);
        check(blockedReason(MODE_NORMAL, INTERRUPTION_FILTER_ALL) == null);
        check(blockedReason(MODE_NORMAL, INTERRUPTION_FILTER_ALARMS) == null);
        for (int filter : new int[]{INTERRUPTION_FILTER_NONE, INTERRUPTION_FILTER_PRIORITY, INTERRUPTION_FILTER_UNKNOWN})
            check(blockedReason(MODE_NORMAL, filter) != null);
        for (int mode : new int[]{MODE_IN_CALL, MODE_RINGTONE, MODE_IN_COMMUNICATION, MODE_CALL_SCREENING})
            check(blockedReason(mode, INTERRUPTION_FILTER_ALL) != null);
        System.out.println("Finder commands, duplicate and stale stop rejection, call and DND guards passed");
        short[] samples = chime();
        check(samples.length * PERIODS * 1000L == RATE * 30000L && DURATION_MS == 30000);
        check(samples[0] == 0 && samples[samples.length-1] == 0);
        int count = 0;
        for (short sample : samples) if (Math.abs(sample) > 1000) count++;
        check(count > RATE/2 && count < RATE);
        long[] vibration = pulses();
        check(vibration.length == PERIODS * 2 && vibration[0] == 0);
        check(Arrays.stream(vibration).sum() <= 30000);
        for (int i=1; i<vibration.length; i++) check(vibration[i] > 0);
        System.out.println("Finder finite 30-second chime and vibration envelopes passed without playback");
    }
}
JAVA
javac --release 8 -cp "$platform" -d "$out" android/src/local/galaxylink/PhoneFinder.java "$out/FinderTest.java"
java -cp "$out:$platform" local.galaxylink.FinderTest
