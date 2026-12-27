package local.galaxylink;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import android.service.notification.StatusBarNotification;
import android.telecom.TelecomManager;
import java.util.ArrayList;

/** Reads call notifications on the main thread. `calls.blood` decides what they mean and offer. */
final class PhoneCalls {
    private static Alerts listener;
    private static final Ids<PendingIntent> intents = new Ids<>();

    static void start(Alerts service) {
        listener = service;
        Core.call(Core.CALLS_OFF, false);
        publish(service);
    }

    static void stop() {
        Alerts service = listener;
        listener = null;
        if (service != null) publish(service);
    }

    static void posted(StatusBarNotification event) {
        if (listener != null && (candidate(event) || tracked(event))) publish(listener);
    }

    static void removed(StatusBarNotification event) {
        if (listener == null || (!candidate(event) && !tracked(event))) return;
        Core.call(Core.CALL_REMOVED, event.getKey());
        publish(listener);
    }

    private static boolean tracked(StatusBarNotification event) {
        return event != null && Core.call(Core.CALL_TRACKED, event.getKey()).flag();
    }

    private static boolean candidate(StatusBarNotification event) {
        if (event == null || !Process.myUserHandle().equals(event.getUser())) return false;
        Notification n = event.getNotification();
        return n != null && Notification.CATEGORY_CALL.equals(n.category)
                && (n.flags & Notification.FLAG_GROUP_SUMMARY) == 0;
    }

    // The finder may need to avoid ringing even when call sync is turned off.
    static boolean inCall() {
        if (listener == null) return false;
        try {
            for (StatusBarNotification event : listener.getActiveNotifications())
                if (candidate(event)) return true;
        } catch (RuntimeException unavailable) { /* Finder also checks the phone audio mode. */ }
        return false;
    }

    private static boolean dialer(Context c, String pkg) {
        TelecomManager telecom = c.getSystemService(TelecomManager.class);
        if (telecom != null && (pkg.equals(telecom.getDefaultDialerPackage()) ||
                pkg.equals(telecom.getSystemDialerPackage()))) return true;
        // One UI can post the in-call notification from a separate system package.
        return ("com.samsung.android.incallui".equals(pkg) || "com.android.incallui".equals(pkg)
                || "com.samsung.android.dialer".equals(pkg))
                && c.getPackageManager().checkSignatures(pkg, "android") == PackageManager.SIGNATURE_MATCH;
    }

    private static boolean allowed(StatusBarNotification event, Notification.Action a) {
        PendingIntent p = a.actionIntent;
        return Build.VERSION.SDK_INT >= 31 && !a.isAuthenticationRequired()
                && !a.isContextual() && a.getRemoteInputs() == null
                && p.isImmutable() && (p.isBroadcast() || p.isService() || p.isForegroundService())
                && event.getUid() == p.getCreatorUid() && event.getPackageName().equals(p.getCreatorPackage());
    }

    @SuppressWarnings("deprecation")
    private static void read(Context c, StatusBarNotification event, ArrayList<Object> out) {
        Notification n = event.getNotification();
        out.add(event.getKey());
        out.add(event.getPostTime());
        out.add(n.visibility == Notification.VISIBILITY_SECRET);
        out.add(n.extras == null ? 0 : n.extras.getInt(Notification.EXTRA_CALL_TYPE, 0));
        out.add(dialer(c, event.getPackageName()) && event.getPackageName().equals(event.getOpPkg()));
        out.add(n.actions != null);
        out.add(n.extras != null && n.extras.getBoolean(Notification.EXTRA_CALL_IS_VIDEO));
        int count = out.size(), found = 0;
        out.add(0);
        if (n.actions != null) for (Notification.Action a : n.actions) {
            if (a == null || a.actionIntent == null) continue;
            PendingIntent p = a.actionIntent;
            found++;
            out.add(intents.of(p));
            out.add(a.title == null || a.title.length() > 24 ? "" : a.title.toString());
            for (String role : new String[]{Notification.EXTRA_ANSWER_INTENT, Notification.EXTRA_DECLINE_INTENT,
                    Notification.EXTRA_HANG_UP_INTENT})
                out.add(n.extras != null && p.equals(n.extras.getParcelable(role)));
            out.add(allowed(event, a));
        }
        out.set(count, found);
    }

    static void publish(Context c) {
        boolean enabled = listener != null && Bridge.enabled(c,"sync") && Bridge.enabled(c,"calls");
        byte[] frame = {};
        if (enabled && Link.connected()) {
            try {
                ArrayList<Object> facts = new ArrayList<>();
                facts.add(Bridge.enabled(c, "callActions"));
                facts.add(Bridge.fresh());
                facts.add(0);
                int count = 0;
                intents.next();
                for (StatusBarNotification event : listener.getActiveNotifications()) {
                    if (!candidate(event)) continue;
                    count++;
                    read(c, event, facts);
                }
                facts.set(2, count);
                frame = Core.call(Core.CALLS, facts.toArray()).bytes();
            } catch (RuntimeException unavailable) { /* Reported as off below. */ }
            if (frame.length == 0) {
                enabled = false;
                Bridge.retrySnapshot(c, "call");
            }
        }
        if (frame.length == 0) frame = Core.call(Core.CALLS_OFF, enabled).bytes();
        Link.send(frame, "call");
    }

    static String command(Context c, String action, String target) {
        if (!Link.connected() || listener == null || !Bridge.enabled(c,"sync") ||
                !Bridge.enabled(c,"calls") || !Bridge.enabled(c,"callActions"))
            return "Call controls are off";
        // Refresh immediately before acting. Never dispatch on a replacement call or stale token.
        publish(c);
        Core.Reply answer = Core.call(Core.CALL_ACT, action, target);
        long id = answer.number();
        if (id == 0) {
            String reason = answer.text();
            return reason.isEmpty() ? "Phone control unavailable" : reason;
        }
        PendingIntent intent = intents.find(id);
        Link.send(answer.bytes(), "call");
        if (intent == null) return "Phone could not apply the call action";
        try {
            intent.send();
            return null;
        } catch (PendingIntent.CanceledException | RuntimeException rejected) {
            return "Phone could not apply the call action";
        }
    }
}
