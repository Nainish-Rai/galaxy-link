package local.galaxylink;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Replies and dismissals from the Mac, on the main thread. `alerts.blood` holds the short-lived
 * tokens and checks every request. This class reads live notifications and sends the intent.
 */
final class AlertActions {
    private static Alerts listener;
    // Blood compares reply intents by number. Forgetting the oldest only expires its offer.
    private static long lastIntent;
    private static final Map<PendingIntent,Long> intents = new LinkedHashMap<PendingIntent,Long>(16, 0.75f, true) {
        protected boolean removeEldestEntry(Map.Entry<PendingIntent,Long> e) { return size() > 512; }
    };

    static void start(Alerts service) {
        Core.call(Core.NOTICE_RESET, false);
        listener = service;
    }
    static void stop(Alerts service) {
        if (listener != service) return;
        listener = null;
        intents.clear();
        Core.call(Core.NOTICE_RESET, true);
    }

    static boolean dismissals(Context c) {
        return listener != null && Bridge.enabled(c,"sync") && Bridge.enabled(c,"alerts") && Bridge.enabled(c,"dismiss");
    }
    static boolean replies(Context c) {
        return Build.VERSION.SDK_INT >= 31 && listener != null && Bridge.enabled(c,"sync") &&
                Bridge.enabled(c,"alerts") && Bridge.enabled(c,"preview") && Bridge.enabled(c,"replies");
    }

    /** The settings and session in the order `read_now` in `ops.blood` reads them. */
    static List<Object> now(Context c) {
        ArrayList<Object> out = new ArrayList<>(48);
        out.add(SystemClock.elapsedRealtime());
        out.add(Link.session());
        out.add(c.getPackageName());
        out.add(listener != null);
        out.add(Build.VERSION.SDK_INT >= 31);
        for (String key : new String[]{"sync","alerts","preview","replies","dismiss"}) out.add(Bridge.enabled(c,key));
        out.add(Bridge.continuity);
        out.add(Bridge.v2);
        return out;
    }

    /** Adds one action. Those without text input only matter when they share a reply's intent. */
    static boolean read(StatusBarNotification event, Notification.Action a, List<Object> out, boolean everyIntent) {
        RemoteInput[] inputs = a.getRemoteInputs();
        PendingIntent p = a.actionIntent;
        int count = inputs == null ? 0 : inputs.length;
        Long id = p == null ? null : intents.get(p);
        if (count == 0 && (!everyIntent || id == null)) return false;
        if (id == null && p != null) intents.put(p, id = ++lastIntent);
        RemoteInput input = count == 0 ? null : inputs[0];
        String key = input == null || !input.getAllowFreeFormInput() ? null : input.getResultKey();
        boolean usable = Build.VERSION.SDK_INT >= 31 && p != null && !a.isAuthenticationRequired() && !a.isContextual() &&
                !p.isImmutable() && (p.isBroadcast() || p.isService() || p.isForegroundService()) &&
                event.getUid() == p.getCreatorUid() && event.getPackageName().equals(p.getCreatorPackage());
        out.add(id == null ? 0 : id);
        out.add(count);
        out.add(key);
        out.add(a.getSemanticAction());
        out.add(a.title == null || a.title.length() > 24 ? "" : a.title.toString());
        out.add(usable);
        return true;
    }

    /** Offers new tokens for alerts the Mac still shows after a route change. */
    static void stateChanged(Context c) {
        if (listener != null) listener.flushRemovals();
        if (!Core.call(Core.ALERTS_CHANGED, now(c).toArray()).flag() || listener == null) return;
        try {
            for (StatusBarNotification event : listener.getActiveNotifications()) {
                if (event == null) continue;
                for (boolean dismissal : new boolean[]{false, true}) {
                    List<Object> facts = now(c);
                    String fresh = Bridge.fresh();
                    facts.add(dismissal);
                    facts.add(fresh);
                    List<Object> renewed = new ArrayList<>(facts);
                    Alerts.read(event, facts, false);
                    byte[] frame = Core.call(Core.RENEW, facts.toArray()).bytes();
                    if (frame.length == 0 || !Link.send(frame, "alerts")) continue;
                    renewed.add(event.getKey());
                    Core.call(Core.RENEWED, renewed.toArray());
                }
            }
        } catch (RuntimeException unavailable) { Bridge.retrySnapshot(c, "alerts"); }
    }

    /** The accepted request's ID. Null when there is nothing left to do. */
    private static String accept(Context c, int op, byte[] line) {
        List<Object> facts = now(c);
        facts.add(line);
        facts.add(System.currentTimeMillis());
        Core.Reply r = Core.call(op, facts.toArray());
        long step = r.number();
        if (step == 1) Link.send(r.bytes());
        return step == 2 ? r.text() : null;
    }

    private static Core.Reply target(Context c, int op, StatusBarNotification[] active) {
        List<Object> facts = now(c);
        facts.add(active.length);
        for (StatusBarNotification event : active) Alerts.read(event, facts, true);
        return Core.call(op, facts.toArray());
    }

    static void reply(Context c, byte[] line) {
        String id = accept(c, Core.REPLY, line);
        if (id == null) return;
        String reason;
        try { reason = send(c); }
        catch (PendingIntent.CanceledException | RuntimeException unavailable) { reason = "unavailable"; }
        Link.send(Core.call(Core.REPLY_RESULT, id, reason).bytes());
    }

    private static String send(Context c) throws PendingIntent.CanceledException {
        StatusBarNotification[] active = present(listener.getActiveNotifications());
        Core.Reply r = target(c, Core.REPLY_TARGET, active);
        int at = (int)r.number();
        if (at <= 0 || at > active.length) {
            String reason = r.text();
            return reason.isEmpty() ? "unavailable" : reason;
        }
        long intent = r.number();
        String text = r.text();
        for (Notification.Action action : active[at - 1].getNotification().actions) {
            if (action == null || action.actionIntent == null || action.getRemoteInputs() == null) continue;
            Long known = intents.get(action.actionIntent);
            if (known == null || known != intent) continue;
            RemoteInput input = action.getRemoteInputs()[0];
            Intent result = new Intent();
            Bundle values = new Bundle();
            values.putCharSequence(input.getResultKey(), text);
            RemoteInput.addResultsToIntent(new RemoteInput[]{input}, result, values);
            RemoteInput.setResultsSource(result, RemoteInput.SOURCE_FREE_FORM_INPUT);
            action.actionIntent.send(c, 0, result);
            return "sent"; // Accepted by Android. The messaging app owns actual delivery.
        }
        return "expired";
    }

    static void dismiss(Context c, byte[] line) {
        String id = accept(c, Core.DISMISS, line);
        if (id == null) return;
        boolean ok = false;
        try {
            StatusBarNotification[] active = present(listener.getActiveNotifications());
            int at = (int)target(c, Core.DISMISS_TARGET, active).number();
            if (at > 0 && at <= active.length) {
                listener.cancelNotification(active[at - 1].getKey());
                ok = true; // Android accepted the request. A removal event clears the mirror.
            }
        } catch (RuntimeException unavailable) { /* Reported as failed. */ }
        Link.send(Core.call(Core.DISMISS_RESULT, id, ok).bytes());
    }

    private static StatusBarNotification[] present(StatusBarNotification[] active) {
        ArrayList<StatusBarNotification> out = new ArrayList<>();
        for (StatusBarNotification event : active) if (event != null) out.add(event);
        return out.toArray(new StatusBarNotification[0]);
    }
}
