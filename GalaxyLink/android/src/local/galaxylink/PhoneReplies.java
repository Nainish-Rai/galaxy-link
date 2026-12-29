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
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.UUID;
import org.json.JSONObject;

/** Main thread only. The Mac receives a short-lived capability, never an Android intent. */
final class PhoneReplies {
    private static Alerts listener;
    private static final LinkedHashMap<String,Target> offers = new LinkedHashMap<>();
    private static final HashMap<String,Long> requests = new HashMap<>();
    private static final long LIFETIME = 10 * 60 * 1000L;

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
        return Build.VERSION.SDK_INT >= 31 && listener != null &&
            Bridge.enabled(c,"sync") && Bridge.enabled(c,"alerts") &&
            Bridge.enabled(c,"preview") && Bridge.enabled(c,"replies");
    }

    static boolean enabled(Context c) { return Bridge.continuity && allowed(c); }

    static void stateChanged(Context c) {
        if (!allowed(c)) { offers.clear(); return; }
        offers.values().removeIf(target -> target.expires <= SystemClock.elapsedRealtime());
        if (!enabled(c) || !Link.connected() ||
                offers.values().stream().noneMatch(t -> !t.spent && !t.live())) return;
        // The paired Mac may still have the original banner after a route
        // change. Rotate its token only for the exact same live action.
        try {
            for (StatusBarNotification n : listener.getActiveNotifications()) {
                if (n == null) continue;
                Target target = offers.get(Bridge.digest(n.getKey()));
                if (target == null || target.spent || target.live()) continue;
                String body = Alerts.preview(c,n);
                if (body == null || "New notification".equals(body) || !target.matches(n,body,inspect(n))) continue;
                Object session = Link.sessionKey();
                String next = UUID.randomUUID().toString();
                if (session != null && Link.send(Bridge.message("replyRefresh","id",target.token,"token",next))) {
                    target.token = next;
                    target.route = session;
                }
            }
        } catch (RuntimeException unavailable) { Bridge.retrySnapshot(c, "replyRefresh"); }
    }

    static void remove(String notice) { offers.remove(notice); }

    private static final class Target {
        String token = UUID.randomUUID().toString();
        Object route = Link.sessionKey();
        final long expires = SystemClock.elapsedRealtime() + LIFETIME;
        final long posted;
        final String bodyHash, resultKey;
        final PendingIntent action;
        boolean spent;

        Target(StatusBarNotification event, String body, Notification.Action reply) {
            posted = event.getPostTime();
            bodyHash = Bridge.digest(body);
            resultKey = reply.getRemoteInputs()[0].getResultKey();
            action = reply.actionIntent;
        }

        boolean live() { return route != null && route == Link.sessionKey() && SystemClock.elapsedRealtime() < expires; }

        boolean matches(StatusBarNotification event, String body, Notification.Action reply) {
            return body != null && reply != null && posted == event.getPostTime() &&
                    bodyHash.equals(Bridge.digest(body)) && action.equals(reply.actionIntent) &&
                    resultKey.equals(reply.getRemoteInputs()[0].getResultKey());
        }
    }

    private static Notification.Action inspect(StatusBarNotification event) {
        Notification n = event.getNotification();
        CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE);
        if (title == null || title.toString().trim().isEmpty() || n.actions == null ||
                (n.flags & Notification.FLAG_LOCAL_ONLY) != 0 ||
                !event.getPackageName().equals(event.getOpPkg())) return null;

        Notification.Action candidate = null;
        for (Notification.Action action : n.actions) {
            if (action == null) continue;
            RemoteInput[] inputs = action.getRemoteInputs();
            if (inputs == null || inputs.length == 0) continue;
            // Don't guess which conversation, action, or text field the user meant.
            if (candidate != null || inputs.length != 1 || inputs[0] == null ||
                    !inputs[0].getAllowFreeFormInput() || inputs[0].getResultKey() == null ||
                    inputs[0].getResultKey().isEmpty()) return null;
            if (action.getSemanticAction() != Notification.Action.SEMANTIC_ACTION_REPLY) {
                if (action.getSemanticAction() != Notification.Action.SEMANTIC_ACTION_NONE ||
                        action.title == null || !"reply".equals(action.title.toString().trim().toLowerCase(Locale.ROOT)))
                    return null;
            }
            PendingIntent p = action.actionIntent;
            if (p == null || action.isAuthenticationRequired() || action.isContextual() || p.isImmutable() ||
                    !(p.isBroadcast() || p.isService() || p.isForegroundService()) ||
                    event.getUid() != p.getCreatorUid() || !event.getPackageName().equals(p.getCreatorPackage()))
                return null;
            candidate = action;
        }
        return candidate;
    }

    // Called after the ordinary notification and privacy filters in Alerts.
    static String offer(Alerts service, StatusBarNotification event, String notice, String body) {
        Target previous = offers.remove(notice);
        if (service != listener || !enabled(service) || !Link.connected() || "New notification".equals(body))
            return null;
        try {
            Notification.Action action = inspect(event);
            if (action == null) return null;
            Target next = previous != null && previous.live() && previous.matches(event,body,action)
                    ? previous : new Target(event,body,action);
            if (offers.size() >= 256) offers.remove(offers.keySet().iterator().next());
            offers.put(notice,next);
            return next.spent ? null : next.token;
        } catch (RuntimeException unavailable) { return null; }
    }

    private static boolean uuid(Object field) {
        if (!(field instanceof String) || ((String) field).length() != 36) return false;
        try { return UUID.fromString((String) field).toString().equals(field); }
        catch (IllegalArgumentException bad) { return false; }
    }

    private static boolean validText(String text) {
        if (text.length() > 4096 || text.getBytes(StandardCharsets.UTF_8).length > 4096 ||
                !StandardCharsets.UTF_8.newEncoder().canEncode(text)) return false;
        boolean visible = false;
        for (int i=0; i<text.length();) {
            int ch = text.codePointAt(i);
            i += Character.charCount(ch);
            if (Character.isISOControl(ch) && ch != '\r' && ch != '\n' && ch != '\t') return false;
            if (!Character.isWhitespace(ch) && !Character.isSpaceChar(ch) &&
                    Character.getType(ch) != Character.FORMAT) visible = true;
        }
        return visible;
    }

    static void receive(Context c, JSONObject frame) {
        if (!Link.connected() || !Bridge.continuity || !uuid(frame.opt("id"))) return;
        String id = frame.optString("id");
        String reason;
        try { reason = dispatch(c,frame,id); }
        catch (PendingIntent.CanceledException | RuntimeException unavailable) { reason = "unavailable"; }
        Link.send(Bridge.message("replyResult","id",id,"ok","sent".equals(reason),"reason",reason));
    }

    private static String dispatch(Context c, JSONObject frame, String id) throws PendingIntent.CanceledException {
        if (!enabled(c)) return "blocked";
        if (frame.length() != 5 || !"reply".equals(frame.opt("kind")) || !uuid(frame.opt("token")) ||
                !(frame.opt("text") instanceof String) || !validText(frame.optString("text")) ||
                !(frame.opt("at") instanceof Long || frame.opt("at") instanceof Integer)) return "invalid";
        long now = System.currentTimeMillis(), at = frame.optLong("at"), elapsed = SystemClock.elapsedRealtime();
        requests.values().removeIf(expiry -> expiry <= elapsed);
        if (at < now - 10000 || at > now + 5000 || requests.containsKey(id)) return "expired";
        if (requests.size() >= 128) return "blocked";
        requests.put(id,elapsed + 16000);
        for (String notice : offers.keySet()) {
            Target target = offers.get(notice);
            if (!target.token.equals(frame.optString("token"))) continue;
            if (target.spent || !target.live()) return "expired";
            target.spent = true;
            return send(c,notice,target,frame.optString("text"));
        }
        return "expired";
    }

    private static String send(Context c, String notice, Target target, String text) throws PendingIntent.CanceledException {
        RemoteInput input = null;
        for (StatusBarNotification active : listener.getActiveNotifications()) {
            if (active == null) continue;
            if (notice.equals(Bridge.digest(active.getKey()))) {
                String body = Alerts.preview(c,active);
                if (body == null || "New notification".equals(body)) return "blocked";
                Notification.Action action = inspect(active);
                if (input != null || !target.matches(active,body,action)) return "expired";
                input = action.getRemoteInputs()[0];
            } else {
                // A mutable intent shared between conversations may have changed its destination.
                Notification.Action[] actions = active.getNotification().actions;
                if (actions != null) for (Notification.Action other : actions)
                    if (other != null && target.action.equals(other.actionIntent)) return "blocked";
            }
        }
        if (input == null || !target.live()) return "expired";
        Intent result = new Intent();
        Bundle values = new Bundle();
        values.putCharSequence(input.getResultKey(),text);
        RemoteInput.addResultsToIntent(new RemoteInput[]{input},result,values);
        RemoteInput.setResultsSource(result,RemoteInput.SOURCE_FREE_FORM_INPUT);
        target.action.send(c,0,result);
        return "sent"; // Accepted by Android. The messaging app owns actual delivery.
    }
}
