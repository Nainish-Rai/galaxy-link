package local.galaxylink;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.LinkedHashSet;
import java.util.UUID;

/**
 * Main-thread hub between the link and the features. `Core.INBOUND` has decoded or named each
 * message. A feature gets its line as UTF-8 bytes without the newline, and answers with `Link.send`.
 */
final class Bridge {
    static final byte[] ACK = Core.utf8("{\"kind\":\"ack\"}\n"), TEST = Core.utf8("{\"kind\":\"test\"}\n");
    static int received, acknowledged;
    static boolean listening, detecting;
    static String result = "";
    static String pairingAddress = "";
    static volatile boolean continuity, v2, presence;
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("options", 0); }
    static boolean enabled(Context c, String key) { return prefs(c).getBoolean(key, !"codes".equals(key)); }
    static String fresh() { return UUID.randomUUID().toString(); }
    static boolean unlocked(Context c) {
        return !c.getSystemService(KeyguardManager.class).isDeviceLocked() &&
                c.getSystemService(PowerManager.class).isInteractive();
    }
    static void start(Context c) {
        if (enabled(c, "sync")) Link.start(c.getApplicationContext());
    }

    // Main thread. Listen only while a paired route exists. Most battery broadcasts
    // change temperature, voltage or charging state, none of which the Mac displays.
    private static Object session;
    private static Battery battery;
    private static final class Battery extends BroadcastReceiver {
        int percent = -1;
        static int level(Intent intent) {
            if (intent == null || !Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) return -1;
            int value = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
            return scale > 0 && value >= 0 && value <= scale ? Math.round(value * 100f / scale) : -1;
        }
        @Override public void onReceive(Context c, Intent intent) {
            if (this != battery) return;
            int next = level(intent);
            if (next < 0 || next == percent) return;
            percent = next;
            if (session != null && session == Link.sessionKey()) publishStatus(c);
        }
    }

    private static void publishStatus(Context c) {
        if (battery == null) {
            Context app = c.getApplicationContext();
            Battery observer = new Battery();
            IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            try {
                Intent sticky = Build.VERSION.SDK_INT >= 33
                        ? app.registerReceiver(observer, filter, Context.RECEIVER_NOT_EXPORTED)
                        : app.registerReceiver(observer, filter);
                battery = observer;
                observer.percent = Battery.level(sticky);
            } catch (RuntimeException unavailable) {
                retrySnapshot(app, "status");
            }
        }
        int percent = battery == null ? -1 : battery.percent;
        if (percent < 0) {
            percent = c.getSystemService(BatteryManager.class)
                    .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            if (battery != null) battery.percent = percent;
        }
        // The order `Health` is read in `ops.blood`, which drops features the Mac cannot use.
        Link.send(Core.call(Core.STATUS, percent,
            listening && enabled(c,"alerts"), detecting && enabled(c,"clip"), enabled(c,"preview"), enabled(c,"clip"),
            continuity, AlertActions.replies(c), enabled(c,"drop"), enabled(c,"handoff"), v2, AlertActions.dismissals(c),
            PhonePhotos.enabled(c), PhoneHotspot.enabled(c), PhoneWebcam.enabled(c),
            presence).bytes(), "status");
    }

    // Saturated queues and temporary provider errors are retried here. Rebuild
    // only failed snapshots from live state. Never retain a frame, retry a
    // command or carry a retry to a new session.
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final LinkedHashSet<String> pending = new LinkedHashSet<>();
    private static Runnable retry;
    private static int delay = 1000;
    static void retrySnapshot(Context c, String kind) {
        switch (kind) {
            case "status": case "media": case "call": case "finder": case "alerts": case "deliveries": case "toggles": break;
            default: return;
        }
        if (session == null || session != Link.sessionKey()) return;
        pending.add(kind);
        if (retry != null) return;
        Context app = c.getApplicationContext();
        retry = () -> {
            retry = null;
            String[] kinds = pending.toArray(new String[0]);
            pending.clear();
            if (session != Link.sessionKey()) return;
            for (String failed : kinds) {
                switch (failed) {
                    case "status": publishStatus(app); break;
                    case "media": PhoneMedia.publish(app); break;
                    case "call": PhoneCalls.publish(app); break;
                    case "finder": PhoneFinder.publish(app); break;
                    case "deliveries": PhoneDeliveries.publish(app); break;
                    case "toggles": PhoneToggles.publish(app); break;
                    case "alerts": AlertActions.stateChanged(app); break;
                }
            }
            if (pending.isEmpty()) delay = 1000;
        };
        main.postDelayed(retry, delay);
        delay = Math.min(60000, delay * 2);
    }

    static void stateChanged(Context c) { refresh(c, true); }
    // PhoneCalls and PhoneMedia publish as part of start/stop.
    static void listenerChanged(Context c) { refresh(c, false); }

    private static void refresh(Context c, boolean refreshPlayersAndCalls) {
        Object route = Link.sessionKey();
        if (session != route) {
            session = route;
            if (retry != null) main.removeCallbacks(retry);
            retry = null;
            pending.clear();
            delay = 1000;
        }
        pairingAddress = Link.pairingAddress();
        continuity = Link.supportsContinuity();
        v2 = Link.supportsV2();
        presence = Link.supportsPresence();
        Handoff.stateChanged(c, continuity);
        UniversalDrop.stateChanged(c);
        if (route != null) publishStatus(c);
        else if (battery != null) {
            c.getApplicationContext().unregisterReceiver(battery);
            battery = null;
        }
        AlertActions.stateChanged(c);
        PhoneDeliveries.publish(c);
        PhoneToggles.stateChanged(c);
        PhonePhotos.stateChanged(c);
        PhoneWebcam.stateChanged(c);
        PhoneHotspot.stateChanged(c);
        PhoneFinder.publish(c);
        if (refreshPlayersAndCalls) {
            PhoneMedia.publish(c);
            PhoneCalls.publish(c);
        }
    }

    static void probed(Context c, boolean image) {
        if (!enabled(c,"sync")) return;
        Link.send(TEST);
        stateChanged(c);
        if (image && enabled(c,"clip")) ImageTransfer.test(c);
    }

    /** A message `Core.INBOUND` decoded on the connection's thread. Runs on the main thread. */
    static void receive(Context c, int kind, Core.Reply msg, byte[] line) {
        if (!enabled(c,"sync")) return;
        switch (kind) {
            case 4: control(c, line); break;
            case 6: {
                String job = msg.text();
                if (!job.isEmpty()) ImageTransfer.ack(job, msg.flag(), msg.flag(), (int)msg.number());
                else { acknowledged++; result="Mac received the text"; }
                break;
            }
            case 7: {
                String text = msg.text();
                if (!enabled(c,"clip") || text.isEmpty()) return;
                ImageTransfer.cancel();
                try {
                    c.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Galaxy Link from Mac", text));
                    received++;
                    Link.send(ACK);
                } catch (SecurityException ignored) { result="Android blocked clipboard access"; }
                break;
            }
            case 8: feature(c, msg.text(), line); break;
        }
    }

    private static void feature(Context c, String kind, byte[] line) {
        boolean two = v2 && Link.supportsV2();
        switch (kind) {
            case "photoRequest": if (two) PhonePhotos.receive(c, line); break;
            case "webcam": if (two) PhoneWebcam.receive(c, line); break;
            case "hotspot": if (two) PhoneHotspot.receive(c, line); break;
            case "presence": if (two) PhoneLock.answer(line); break;
            case "toggle": if (two) PhoneToggles.receive(c, line); break;
            case "lockResult": if (two) PhoneLock.finished(line); break;
            case "dismiss": if (two) AlertActions.dismiss(c, line); break;
            case "reply": if (continuity) AlertActions.reply(c, line); break;
            case "handoff": case "handoffResult": if (continuity) Handoff.receive(c, line); break;
            default: if (continuity) UniversalDrop.receive(c, line);
        }
    }

    private static void control(Context c, byte[] line) {
        if (!Link.connected()) return;
        Core.Reply r = Core.call(Core.COMMAND, System.currentTimeMillis(), SystemClock.elapsedRealtime(), line);
        int group = (int)r.number();
        if (group == 0) return;
        if (group == 1) { Link.send(r.bytes()); return; }
        String id = r.text(), action = r.text(), target = r.text(), error;
        try {
            switch (group) {
                case 3: error = PhoneMedia.command(c, action, target); break;
                case 4: error = PhoneFinder.command(c, action, target); break;
                case 5: error = PhoneCalls.command(c, action, target); break;
                default: error = "Unknown phone control";
            }
        } catch (RuntimeException unavailable) { error = "Phone control unavailable"; }
        Link.send(Core.call(Core.RESULT, id, error, error == null).bytes());
    }

    static final String WAITING = "Waiting for the new copy";
    private static long lastAutoCopy;
    static String sendClipboard(Context c, boolean automatic, boolean imageOnly, long since) {
        if (!enabled(c,"sync") || !enabled(c,"clip") || !Link.connected()) return "Connect to your Mac first";
        if (!unlocked(c)) return "Unlock your phone first";
        ClipData data;
        try { data = c.getSystemService(ClipboardManager.class).getPrimaryClip(); }
        catch (SecurityException e) { return "Android blocked clipboard access"; }
        boolean empty = data == null || data.getItemCount() == 0;
        ClipDescription desc = empty ? null : data.getDescription();
        long time = empty ? 0 : desc.getTimestamp();
        boolean image = !empty && desc.hasMimeType("image/*");
        android.net.Uri uri = empty ? null : ImageCodec.contentUri(data, image || imageOnly);
        int choice = (int)Core.call(Core.CLIP_CHOICE, automatic, imageOnly, empty,
                !empty && desc.getExtras()!=null && desc.getExtras().getBoolean(ClipDescription.EXTRA_IS_SENSITIVE),
                !empty && "Galaxy Link from Mac".contentEquals(String.valueOf(desc.getLabel())),
                image, uri != null, time, since, lastAutoCopy, System.currentTimeMillis()).number();
        if (choice == 1) return "Copy text or an image first";
        if (choice == 2) return WAITING;
        if (choice >= 4 && automatic) lastAutoCopy = time;
        if (choice >= 3) ImageTransfer.cancel();
        if (choice == 3) return "Sensitive items stay on your phone";
        if (choice == 4) return ImageTransfer.start(c, uri, image || imageOnly);
        CharSequence t = choice == 5 ? data.getItemAt(0).getText() : null;
        byte[] frame = t == null || t.length() > 16384 ? new byte[0] : Core.call(Core.CLIP, t.toString()).bytes();
        if (frame.length == 0) return "Skipped sensitive, large or unsupported content";
        return Link.send(frame) ? "Sending to Mac" : "Mac unavailable";
    }
}
