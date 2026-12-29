package local.galaxylink;

import android.app.*;
import android.content.*;
import android.os.*;

/**
 * Connects the reviewed screen, the camera worker and the Wi-Fi channel. `webcam.blood` decides
 * whether a session may start, go live, send a frame or continue.
 */
final class PhoneWebcam {
    private static final int NOTICE = 7331;
    private static final String CHANNEL = "webcam-requests";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Session current;

    static boolean enabled(Context c) {
        return Bridge.enabled(c,"sync") && Bridge.enabled(c,"webcam");
    }

    private static final class Session {
        final Context app;
        final String id;
        final Link.ImageRoute route;
        final Runnable watch = this::check;
        WebcamActivity screen;
        volatile boolean live;

        Session(Context c, String id, Link.ImageRoute route) {
            app = c.getApplicationContext();
            this.id = id;
            this.route = route;
        }
        boolean valid() { return route.current() && route.wifi() && Bridge.v2 && enabled(app); }
        /** The user is still looking at the unlocked camera screen. */
        boolean present() {
            return screen != null && screen.hasWindowFocus() && Bridge.unlocked(app) && screen.hasPermission();
        }
        void check() {
            if (this != current) return;
            String over = Core.call(CoreShare.WEBCAM_CHECK, valid(), present(), SystemClock.elapsedRealtime()).text();
            if (over.equals("go")) MAIN.postDelayed(watch, 500);
            else end(over.isEmpty() ? "stopped" : over);
        }
        void end(String state) {
            if (current != this) return;
            live = false;
            current = null;
            MAIN.removeCallbacks(watch);
            byte[] report = Core.call(CoreShare.WEBCAM_END, id, state).bytes();
            dismiss(app);
            if (screen != null) screen.closePreview();
            if (route.current()) Link.send(report);
        }
    }

    static void stateChanged(Context c) {
        if (current != null && !current.valid()) current.end("stopped");
    }

    static boolean pending() {
        Session s = current;
        return s != null && !Core.call(CoreShare.WEBCAM_PENDING, s.valid(), SystemClock.elapsedRealtime()).text().isEmpty();
    }

    static void review(Activity activity) {
        if (pending() && Bridge.unlocked(activity)) activity.startActivity(intent(activity,current.id));
    }

    static boolean attach(WebcamActivity activity, String id) {
        Session s = current;
        if (s == null || !Core.call(CoreShare.WEBCAM_ATTACH, id, s.valid(), SystemClock.elapsedRealtime()).flag()) return false;
        s.screen = activity;
        dismiss(activity);
        return true;
    }

    static boolean approve(WebcamActivity activity) {
        Session s = current;
        if (s == null || s.screen != activity) return false;
        byte[] report = Core.call(CoreShare.WEBCAM_APPROVE, s.valid(), s.present(), SystemClock.elapsedRealtime()).bytes();
        // A session the Mac was not told about never sends a frame.
        if (report.length == 0 || !Link.send(report)) return false;
        s.live = true;
        return true;
    }

    static void stop(WebcamActivity activity, String state) {
        if (current != null && current.screen == activity) current.end(state);
    }

    // Each camera worker may encode only when the Mac has acknowledged the last
    // frame. The producer also caps the frame rate and keeps one local bitmap.
    static boolean ready(WebcamActivity activity) {
        Session s = current;
        return s != null && s.live && s.screen == activity && s.route.current() && Core.call(CoreShare.WEBCAM_READY).flag();
    }

    static void publish(WebcamActivity activity, byte[] jpeg, Handler worker) {
        Session s = current;
        if (s == null || s.screen != activity || !s.live) return;
        int seq = (int)Core.call(CoreShare.WEBCAM_PUBLISH, s.valid(), s.present(), jpeg.length, SystemClock.elapsedRealtime()).number();
        if (seq == 0) return;
        if (seq < 0) { s.end("stopped"); return; }
        if (!worker.post(() -> {
            if (!s.live) return;
            try {
                if (s.route.sendChunk(Core.call(CoreShare.WEBCAM_FRAME, s.id, seq, jpeg).bytes(), () -> s.live && s.route.current())) return;
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            MAIN.post(() -> s.end("failed"));
        })) s.end("failed");
    }

    static void receive(Context context, byte[] line) {
        if (!Bridge.v2) return;
        Session s = current;
        Link.ImageRoute route = new Link.ImageRoute();
        Core.Reply r = Core.call(CoreShare.WEBCAM, s != null && s.valid(), route.current() && route.wifi(), enabled(context),
                System.currentTimeMillis(), SystemClock.elapsedRealtime(), line);
        String ended = r.text();
        if (!ended.isEmpty() && s != null) s.end(ended);
        int step = (int)r.number();
        if (step == 0 || !Link.send(r.bytes()) || step != 2) return;
        String id = r.text();
        Core.call(CoreShare.WEBCAM_STARTED, id, SystemClock.elapsedRealtime());
        current = new Session(context,id,route);
        MAIN.postDelayed(current.watch,500);
        try { announce(context,id); } catch (RuntimeException ignored) { /* Main also offers Review. */ }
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
