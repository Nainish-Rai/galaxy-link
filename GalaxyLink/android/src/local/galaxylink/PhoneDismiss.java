package local.galaxylink;

import android.app.Notification;
import android.content.Context;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.json.JSONObject;

/** Main-thread capability table. Android notification keys never leave the phone. */
final class PhoneDismiss {
    private static final long LIFETIME = 24 * 60 * 60 * 1000L;
    private static final Map<String,Target> offers = new LinkedHashMap<>();
    private static final Map<String,Long> requests = new HashMap<>();
    private static Alerts listener;

    static void start(Alerts service) {
        offers.clear();
        listener = service;
    }

    static void stop(Alerts service) {
        if (listener == service) {
            listener = null;
            offers.clear();
        }
    }

    private static boolean allowed(Context c) {
        return listener != null && Bridge.enabled(c,"sync") && Bridge.enabled(c,"alerts") &&
                Bridge.enabled(c,"dismiss");
    }

    static boolean enabled(Context c) { return Bridge.v2 && allowed(c); }

    static void remove(String notice) { offers.remove(notice); }

    private static final class Target {
        final String fingerprint;
        final long expires = SystemClock.elapsedRealtime() + LIFETIME;
        Object route = Link.sessionKey();
        String token = UUID.randomUUID().toString();

        Target(String fingerprint) { this.fingerprint = fingerprint; }
        boolean live() {
            return route != null && route == Link.sessionKey() && SystemClock.elapsedRealtime() < expires;
        }
    }

    // Compare untruncated, locally hashed content, including when the user
    // disabled previews. Never accept an update based on its key alone.
    private static String fingerprint(Context c, StatusBarNotification event) {
        Notification n = event.getNotification();
        if (!event.isClearable() || (n.flags & Notification.FLAG_LOCAL_ONLY) != 0 ||
                Alerts.preview(c,event) == null) return null;
        CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
        if ((title != null && title.length() > 8192) || (text != null && text.length() > 8192)) return null;
        return Bridge.digest(event.getPackageName() + "\n" + event.getUid() + "\n" + event.getPostTime()
                + "\n" + n.when + "\n" + (title == null ? "" : Bridge.digest(title.toString()))
                + "\n" + (text == null ? "" : Bridge.digest(text.toString())));
    }

    static String offer(Alerts service, StatusBarNotification event, String notice) {
        Target previous = offers.remove(notice);
        if (service != listener || !enabled(service) || !Link.connected()) return null;
        try {
            String fingerprint = fingerprint(service,event);
            if (fingerprint == null) return null;
            Target target = previous != null && previous.live() && fingerprint.equals(previous.fingerprint)
                    ? previous : new Target(fingerprint);
            if (offers.size() >= 256) offers.remove(offers.keySet().iterator().next());
            offers.put(notice,target);
            return target.token;
        } catch (RuntimeException unavailable) { return null; }
    }

    static void stateChanged(Context c) {
        if (listener != null) listener.flushRemovals();
        if (!allowed(c)) { offers.clear(); return; }
        offers.values().removeIf(target -> target.expires <= SystemClock.elapsedRealtime());
        if (!enabled(c) || !Link.connected() || offers.values().stream().allMatch(Target::live)) return;
        // Keep the original Mac banner through a transport change. Only a
        // still-active, identical posting may receive a fresh capability.
        try {
            for (StatusBarNotification current : listener.getActiveNotifications()) {
                if (current == null) continue;
                Target target = offers.get(Bridge.digest(current.getKey()));
                if (target == null || target.live() || !target.fingerprint.equals(fingerprint(c,current))) continue;
                Object session = Link.sessionKey();
                String next = UUID.randomUUID().toString();
                if (session != null && Link.send(Bridge.message("dismissRefresh","id",target.token,"token",next))) {
                    target.route = session;
                    target.token = next;
                }
            }
        } catch (RuntimeException unavailable) { Bridge.retrySnapshot(c, "dismissRefresh"); }
    }

    private static boolean uuid(Object field) {
        if (!(field instanceof String) || ((String)field).length() != 36) return false;
        try { return UUID.fromString((String)field).toString().equals(field); }
        catch (IllegalArgumentException invalid) { return false; }
    }

    static void receive(Context c, JSONObject frame) {
        if (!Bridge.v2 || !Link.connected() || !uuid(frame.opt("id"))) return;
        String id = frame.optString("id");
        boolean ok;
        try { ok = dispatch(c,frame,id); }
        catch (RuntimeException unavailable) { ok = false; }
        Link.send(Bridge.message("dismissResult","id",id,"ok",ok));
    }

    private static boolean dispatch(Context c, JSONObject frame, String id) {
        if (!enabled(c) || frame.length() != 4 || !"dismiss".equals(frame.opt("kind")) ||
                !uuid(frame.opt("token")) ||
                !(frame.opt("at") instanceof Long || frame.opt("at") instanceof Integer)) return false;
        long at = frame.optLong("at"), now = System.currentTimeMillis(), elapsed = SystemClock.elapsedRealtime();
        requests.values().removeIf(until -> until <= elapsed);
        if (at < now - 10000 || at > now + 5000 || requests.containsKey(id) || requests.size() >= 128) return false;
        requests.put(id,elapsed + 16000);

        String notice = null;
        for (Map.Entry<String,Target> entry : offers.entrySet()) {
            if (entry.getValue().token.equals(frame.opt("token"))) {
                notice = entry.getKey();
                break;
            }
        }
        if (notice == null) return false;
        Target target = offers.remove(notice);
        if (!target.live()) return false;
        String key = null;
        for (StatusBarNotification current : listener.getActiveNotifications()) {
            if (current == null || !notice.equals(Bridge.digest(current.getKey()))) continue;
            if (key != null || !target.fingerprint.equals(fingerprint(c,current))) return false;
            key = current.getKey();
        }
        if (key == null || !target.live() || !enabled(c)) return false;
        listener.cancelNotification(key);
        return true; // Android accepted the request. A removal event clears the mirror.
    }
}
