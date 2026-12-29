package local.galaxylink;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import android.service.notification.StatusBarNotification;
import android.telecom.TelecomManager;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Main-thread only. Never expose a notification key, phone number or action intent to the Mac. */
final class PhoneCalls {
    private static Alerts listener;
    private static Call current;

    static void start(Alerts service) {
        listener = service;
        current = null;
        publish(service);
    }

    static void stop() {
        Alerts service = listener;
        listener = null;
        current = null;
        if (service != null) publish(service);
    }

    static void posted(StatusBarNotification event) {
        if (listener != null && (candidate(event) || matchesCurrent(event))) publish(listener);
    }

    static void removed(StatusBarNotification event) {
        if (listener == null || (!candidate(event) && !matchesCurrent(event))) return;
        if (matchesCurrent(event)) current = null;
        publish(listener);
    }

    private static boolean matchesCurrent(StatusBarNotification event) {
        return event != null && current != null && current.key.equals(event.getKey());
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

    private static final class Call {
        final String key, state;
        final long posted;
        final PendingIntent answer, decline, hangup;
        String id;
        boolean ambiguous, spent;
        Call(StatusBarNotification source, String state, PendingIntent answer,
                PendingIntent decline, PendingIntent hangup) {
            key = source.getKey();
            posted = source.getPostTime();
            this.state = state;
            this.answer = answer;
            this.decline = decline;
            this.hangup = hangup;
        }

        boolean same(Call old) {
            return old != null && ambiguous == old.ambiguous && posted == old.posted
                    && key.equals(old.key) && state.equals(old.state)
                    && Objects.equals(answer, old.answer) && Objects.equals(decline, old.decline)
                    && Objects.equals(hangup, old.hangup);
        }

        PendingIntent action(String action) {
            if (ambiguous || spent) return null;
            if ("answer".equals(action)) return answer;
            if ("decline".equals(action)) return decline;
            if ("hangup".equals(action)) return hangup;
            return null;
        }
    }

    private static boolean allowed(StatusBarNotification event, Notification.Action a) {
        PendingIntent p = a.actionIntent;
        return Build.VERSION.SDK_INT >= 31 && p != null && !a.isAuthenticationRequired()
                && !a.isContextual() && a.getRemoteInputs() == null
                && p.isImmutable() && (p.isBroadcast() || p.isService() || p.isForegroundService())
                && event.getUid() == p.getCreatorUid() && event.getPackageName().equals(p.getCreatorPackage());
    }

    private static String label(CharSequence title) {
        if (title == null || title.length() > 24) return "";
        switch (title.toString().trim().toLowerCase(Locale.ROOT)) {
            case "answer": case "answer call": case "accept": case "accept call": return "answer";
            case "decline": case "reject": case "decline call": case "reject call": return "decline";
            case "end": case "end call": case "hang up": case "hangup": return "hangup";
            default: return "";
        }
    }

    @SuppressWarnings("deprecation")
    private static Call inspect(Context context, StatusBarNotification event, boolean controls) {
        Notification n = event.getNotification();
        int type = n.extras == null ? 0 : n.extras.getInt(Notification.EXTRA_CALL_TYPE, 0);
        String state = type == Notification.CallStyle.CALL_TYPE_INCOMING ? "ringing" :
                type == Notification.CallStyle.CALL_TYPE_ONGOING ? "active" : "unknown";
        if (!dialer(context,event.getPackageName()) || !event.getPackageName().equals(event.getOpPkg())
                || n.actions == null || (type != 0 && "unknown".equals(state)))
            return new Call(event, state, null, null, null);

        // Structured CallStyle identities are independent of UI language. Legacy dialers
        // must offer an exact, unambiguous action label on the live notification.
        PendingIntent answer = null, decline = null, hangup = null;
        HashSet<String> roles = new HashSet<>();
        for (Notification.Action a : n.actions) {
            if (a == null || a.actionIntent == null) continue;
            PendingIntent p = a.actionIntent;
            String role = "";
            if (type == 0) role = label(a.title);
            else if ("ringing".equals(state)) {
                boolean isAnswer = p.equals(n.extras.getParcelable(Notification.EXTRA_ANSWER_INTENT));
                boolean isDecline = p.equals(n.extras.getParcelable(Notification.EXTRA_DECLINE_INTENT));
                if (isAnswer && isDecline) return new Call(event, state, null, null, null);
                if (isAnswer) role = "answer";
                if (isDecline) role = "decline";
            } else if (p.equals(n.extras.getParcelable(Notification.EXTRA_HANG_UP_INTENT))) role = "hangup";
            if (role.isEmpty()) continue;
            if (!roles.add(role)) return new Call(event, state, null, null, null);
            if (!controls || !allowed(event,a)) continue;
            switch (role) {
                case "answer": answer = p; break;
                case "decline": decline = p; break;
                case "hangup": hangup = p; break;
            }
        }
        if (type == 0) {
            boolean incoming = roles.contains("answer") || roles.contains("decline");
            if (incoming == roles.contains("hangup")) return new Call(event, "unknown", null, null, null);
            state = incoming ? "ringing" : "active";
        }
        if (answer != null && answer.equals(decline)) answer = decline = null;
        if (n.extras != null && n.extras.getBoolean(Notification.EXTRA_CALL_IS_VIDEO)) answer = null;
        return new Call(event, state, answer, decline, hangup);
    }

    private static Call read(Context c) {
        Call best = null;
        int count = 0;
        boolean controls = Bridge.enabled(c, "callActions");
        for (StatusBarNotification event : listener.getActiveNotifications()) {
            if (!candidate(event)) continue;
            count++;
            if (event.getNotification().visibility == Notification.VISIBILITY_SECRET) continue;
            Call next = inspect(c, event, controls);
            if (best == null || "ringing".equals(next.state) || "unknown".equals(best.state)) best = next;
        }
        // A dialer action may act on whichever call has focus, so don't dispatch when ambiguous.
        if (best != null) {
            best.ambiguous = count > 1;
            if (best.same(current)) {
                best.id = current.id;
                best.spent = current.spent;
            } else best.id = UUID.randomUUID().toString();
        }
        return best;
    }

    static void publish(Context c) {
        boolean enabled = listener != null && Bridge.enabled(c,"sync") && Bridge.enabled(c,"calls");
        try {
            current = enabled && Link.connected() ? read(c) : null;
        } catch (RuntimeException unavailable) {
            current = null;
            enabled = false;
            Bridge.retrySnapshot(c, "call");
        }
        if (Link.connected()) send(enabled);
    }

    private static void send(boolean enabled) {
        Call call = current;
        Link.send(Bridge.message("call", "enabled", enabled, "state", call == null ? "idle" : call.state,
                "target", call == null ? "" : call.id,
                "canAnswer", call != null && call.action("answer") != null,
                "canDecline", call != null && call.action("decline") != null,
                "canHangup", call != null && call.action("hangup") != null));
    }

    static String command(Context c, String action, String target) {
        if (!Link.connected() || listener == null || !Bridge.enabled(c,"sync") ||
                !Bridge.enabled(c,"calls") || !Bridge.enabled(c,"callActions"))
            return "Call controls are off";
        // Refresh immediately before acting. Never dispatch on a replacement call or stale token.
        publish(c);
        Call call = current;
        if (call == null || !call.id.equals(target)) return "Call changed or ended";
        PendingIntent intent = call.action(action);
        if (intent == null) return "Use your phone for this call";
        call.spent = true;
        send(true);
        try {
            intent.send();
            return null;
        } catch (PendingIntent.CanceledException | RuntimeException rejected) {
            return "Phone could not apply the call action";
        }
    }
}
