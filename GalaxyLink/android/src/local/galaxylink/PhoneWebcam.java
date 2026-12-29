package local.galaxylink;

import android.app.*;
import android.content.*;
import android.os.*;
import android.util.Base64;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.json.JSONObject;

/** Only the current Wi-Fi channel may request a foreground, user-approved session. */
final class PhoneWebcam {
    private static final int NOTICE = 7331;
    private static final String CHANNEL = "webcam-requests";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LinkedHashMap<String,Long> recent = new LinkedHashMap<>();
    private static volatile Session current;

    static boolean enabled(Context c) {
        return Bridge.enabled(c,"sync") && Bridge.enabled(c,"webcam");
    }

    private static final class Session {
        final Context app;
        final String id;
        final Link.ImageRoute route;
        final Runnable watch = this::check;
        final long requested = SystemClock.elapsedRealtime();
        long lastAck = requested;
        WebcamActivity screen;
        volatile boolean live;
        volatile boolean sending;
        int sequence;

        Session(Context c, String id, Link.ImageRoute route) {
            app = c.getApplicationContext();
            this.id = id;
            this.route = route;
        }
        boolean valid() { return route.current() && route.wifi() && Bridge.v2 && enabled(app); }
        boolean expired() {
            long now = SystemClock.elapsedRealtime();
            return live ? now - lastAck >= 10_000 : now - requested >= 60_000;
        }
        void check() {
            if (this != current) return;
            if (!valid() || (live && (!Bridge.unlocked(app) || !screen.hasWindowFocus() || !screen.hasPermission()))) end("stopped");
            else if (expired()) end("expired");
            else MAIN.postDelayed(watch, 500);
        }
        void end(String state) {
            if (current != this) return;
            live = false;
            current = null;
            MAIN.removeCallbacks(watch);
            dismiss(app);
            if (screen != null) screen.closePreview();
            if (route.current()) report(id,state);
        }
    }

    static void stateChanged(Context c) {
        if (current != null && !current.valid()) current.end("stopped");
    }

    static boolean pending() {
        return current != null && !current.live && current.screen == null && !current.expired() && current.valid();
    }

    static void review(Activity activity) {
        if (pending() && Bridge.unlocked(activity)) activity.startActivity(intent(activity,current.id));
    }

    static boolean attach(WebcamActivity activity, String id) {
        if (!pending() || !current.id.equals(id)) return false;
        current.screen = activity;
        dismiss(activity);
        return true;
    }

    static boolean approve(WebcamActivity activity) {
        Session s = current;
        if (s == null || s.screen != activity || s.live || !s.valid() || s.expired() ||
                !activity.hasWindowFocus() || !Bridge.unlocked(activity) || !activity.hasPermission()) return false;
        s.lastAck = SystemClock.elapsedRealtime();
        s.live = report(s.id,"live");
        return s.live;
    }

    static void stop(WebcamActivity activity, String state) {
        if (current != null && current.screen == activity) current.end(state);
    }

    // Each camera worker may encode only when the Mac has acknowledged the last
    // frame. The producer also caps the frame rate and keeps one local bitmap.
    static boolean ready(WebcamActivity activity) {
        Session s = current;
        return s != null && s.live && s.screen == activity && !s.sending && s.route.current();
    }

    static void publish(WebcamActivity activity, byte[] jpeg, Handler worker) {
        Session s = current;
        if (s == null || s.screen != activity || !s.live || s.sending) return;
        if (!s.valid() || s.expired() || !activity.hasWindowFocus() || !Bridge.unlocked(activity)
                || !activity.hasPermission() || jpeg.length == 0 || jpeg.length > 65536) {
            s.end("stopped");
            return;
        }
        s.sending = true;
        int seq = ++s.sequence;
        if (!worker.post(() -> {
            if (!s.live) return;
            JSONObject frame = Bridge.message("webcamFrame","id",s.id,"seq",seq,
                    "data",Base64.encodeToString(jpeg,Base64.NO_WRAP));
            try {
                if (s.route.sendChunk(frame,() -> s.live && s.route.current())) return;
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            MAIN.post(() -> s.end("failed"));
        })) s.end("failed");
    }

    static void receive(Context context, JSONObject msg) {
        if (!Bridge.v2 || msg.length()!=5 || !"webcam".equals(msg.opt("kind"))
                || !(msg.opt("at") instanceof Long || msg.opt("at") instanceof Integer)
                || !(msg.opt("seq") instanceof Integer)) return;
        String id = msg.optString("id","");
        if (id.length()!=36) return;
        try { if (!UUID.fromString(id).toString().equals(id)) return; }
        catch (IllegalArgumentException invalid) { return; }
        String action = msg.optString("action","");
        int seq = msg.optInt("seq");
        long now = System.currentTimeMillis(), at = msg.optLong("at");
        Session s = current;
        if (s != null && (!s.valid() || s.expired())) { s.end("expired"); s = null; }
        if ("stop".equals(action) && seq == 0 && s != null && s.id.equals(id)) {
            s.end("stopped");
            return;
        }
        if (at < now-15_000 || at > now+5_000) return;
        long elapsed = SystemClock.elapsedRealtime();
        if ("ack".equals(action)) {
            if (s != null && s.id.equals(id) && s.live && s.sending && seq == s.sequence) {
                s.lastAck = elapsed;
                s.sending = false;
            }
            return;
        }
        if (!"start".equals(action) || seq != 0) return;
        Link.ImageRoute route = new Link.ImageRoute();
        if (!route.current() || !route.wifi()) return;
        if (!enabled(context)) { report(id,"denied"); return; }
        recent.values().removeIf(until -> until <= elapsed);
        if (recent.containsKey(id)) return;
        if (s != null || recent.size() >= 8) { report(id,"busy"); return; }
        recent.put(id,elapsed + 60_000);
        if (!report(id,"waiting")) return;
        current = new Session(context,id,route);
        MAIN.postDelayed(current.watch,500);
        try { announce(context,id); } catch (RuntimeException ignored) { /* Main also offers Review. */ }
    }

    private static boolean report(String id,String state) {
        return Link.send(Bridge.message("webcamState","id",id,"state",state));
    }

    private static Intent intent(Context c,String id) {
        return new Intent(c,WebcamActivity.class).setAction("local.galaxylink.WEBCAM."+id).putExtra("id",id);
    }

    private static void dismiss(Context context) {
        try { context.getSystemService(NotificationManager.class).cancel(NOTICE); }
        catch (RuntimeException ignored) {}
    }

    private static void announce(Context context,String id) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"Galaxy Webcam",NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(context,NOTICE,intent(context,id),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_CANCEL_CURRENT);
        manager.notify(NOTICE,new Notification.Builder(context,CHANNEL)
                .setSmallIcon(R.drawable.tile).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentTitle("Use Galaxy Webcam?")
                .setContentText("Tap to review the request from your paired Mac.")
                .setTimeoutAfter(60_000).setContentIntent(open).setAutoCancel(true).build());
    }
}
