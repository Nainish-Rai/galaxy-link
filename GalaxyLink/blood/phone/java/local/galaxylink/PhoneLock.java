package local.galaxylink;

import android.content.Context;
import android.os.*;

/** Reports the Bluetooth signal when the Mac asks, and asks the Mac to lock. */
final class PhoneLock {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static String waiting = "";

    static void answer(byte[] line) {
        String id = Core.call(Core.PRESENCE, line).text();
        if (id.isEmpty()) return;
        long asked = Link.session();
        Link.readSignal(rssi -> {
            if (asked == Link.session()) Link.send(Core.call(Core.PRESENCE_ANSWER, id, rssi).bytes());
        });
    }

    static void lock(Context c) {
        if (!Bridge.presence || !Bridge.unlocked(c)) { Bridge.result = "Connect to your Mac first"; return; }
        String id = Bridge.fresh();
        if (!Link.send(Core.call(Core.LOCK, id, System.currentTimeMillis()).bytes())) { Bridge.result = "Mac unavailable"; return; }
        waiting = id;
        Bridge.result = "Locking your Mac…";
        main.postDelayed(() -> {
            if (!id.equals(waiting)) return;
            waiting = "";
            Bridge.result = "No answer from your Mac";
        }, 6000);
    }

    static void finished(byte[] line) {
        String said = Core.call(Core.LOCK_ANSWER, line, waiting).text();
        if (said.isEmpty()) return;
        waiting = "";
        Bridge.result = said;
    }
}
