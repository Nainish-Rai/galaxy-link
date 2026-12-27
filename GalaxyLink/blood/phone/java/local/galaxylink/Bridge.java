package local.galaxylink;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.UUID;

final class Bridge {
    static final byte[] ACK = Core.utf8("{\"kind\":\"ack\"}\n"), TEST = Core.utf8("{\"kind\":\"test\"}\n");
    static int received, acknowledged;
    static boolean listening, detecting;
    static String result = "";
    static String pairingAddress = "";
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("options", 0); }
    static boolean enabled(Context c, String key) { return prefs(c).getBoolean(key, true); }
    static String fresh() { return UUID.randomUUID().toString(); }
    static boolean unlocked(Context c) {
        return !c.getSystemService(KeyguardManager.class).isDeviceLocked() &&
                c.getSystemService(PowerManager.class).isInteractive();
    }
    static void start(Context c) {
        if (enabled(c, "sync")) Link.start(c.getApplicationContext());
    }
    static void stateChanged(Context c) {
        if (!Link.connected()) pairingAddress = "";
        else Link.send(Core.call(Core.STATUS,
            c.getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            listening && enabled(c,"alerts"), detecting && enabled(c,"clip"),
            enabled(c,"preview"), enabled(c,"clip")).bytes());
        PhoneMedia.publish(c);
        PhoneFinder.publish(c);
        PhoneCalls.publish(c);
    }

    /** A message `Core.INBOUND` decoded on the connection's thread. Runs on the main thread. */
    static void receive(Context c, int kind, Core.Reply msg, byte[] line) {
        if (!enabled(c,"sync")) return;
        switch (kind) {
            case 4: control(c, line); break;
            case 5: {
                boolean image = msg.flag();
                if (msg.flag()) pairingAddress = msg.text();
                Link.send(TEST);
                stateChanged(c);
                if (image && enabled(c,"clip")) ImageTransfer.test(c);
                break;
            }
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
