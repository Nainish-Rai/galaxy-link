package local.galaxylink;

import android.app.*;
import android.content.*;
import android.os.*;
import android.widget.Toast;
import java.util.UUID;
import org.json.JSONObject;

/** Main thread only. Retain an accepted page in memory, never in notification extras or preferences. */
final class Handoff {
    private static final int NOTICE = 7232;
    private static final String CHANNEL = "web-handoff";
    private static final Handler timer = new Handler(Looper.getMainLooper());
    private static final HandoffLink.Inbox inbox = new HandoffLink.Inbox();
    private static String outgoing;
    private static boolean ready;

    static boolean enabled(Context c) {
        return Bridge.enabled(c,"sync") && Bridge.enabled(c,"handoff");
    }
    static boolean available(Context c) {
        return ready && enabled(c) && Link.connected();
    }
    static void stateChanged(Context c, boolean continuity) {
        ready = continuity && Link.connected() && enabled(c);
        if (!ready) {
            if (outgoing != null) toast(c, "Connection changed. Check your Mac.");
            outgoing = null;
            if (!enabled(c) && pending()) clear(c);
        }
    }
    static boolean pending() { return inbox.pending(SystemClock.elapsedRealtime()) != null; }
    static HandoffLink page(Context c, String id) {
        return enabled(c) ? inbox.current(id, SystemClock.elapsedRealtime()) : null;
    }
    private static void toast(Context c, String message) {
        Toast.makeText(c.getApplicationContext(), message, Toast.LENGTH_SHORT).show();
    }
    static void send(Context context, HandoffLink link) {
        Context c = context.getApplicationContext();
        if (!available(c) || !Bridge.unlocked(c)) { toast(c, "Connect to your Mac first."); return; }
        if (outgoing != null) { toast(c,"Waiting for your Mac."); return; }
        String id = UUID.randomUUID().toString();
        if (!Link.send(Bridge.message("handoff","id",id,"url",link.url,"at",System.currentTimeMillis()))) {
            toast(c, "Couldn’t send this webpage.");
            return;
        }
        outgoing = id;
        timer.postDelayed(() -> {
            if (!id.equals(outgoing)) return;
            outgoing = null;
            toast(c, "No confirmation. Check your Mac.");
        }, 15000);
    }

    static void receive(Context context, JSONObject frame) {
        Context c = context.getApplicationContext();
        String id = frame.optString("id","");
        if (!HandoffLink.validID(id) || !Link.connected()) return;
        if ("handoffResult".equals(frame.opt("kind"))) {
            if (!id.equals(outgoing) || frame.length()!=3 || !(frame.opt("ok") instanceof Boolean)) return;
            outgoing = null;
            toast(c, frame.optBoolean("ok") ? "Ready in the Galaxy Link menu on your Mac."
                    : "Check Handoff or dismiss the previous page on your Mac.");
            return;
        }
        if (!"handoff".equals(frame.opt("kind"))) return;
        boolean accepted = available(c) && frame.length()==4 && frame.opt("url") instanceof String &&
                (frame.opt("at") instanceof Long || frame.opt("at") instanceof Integer) &&
                inbox.accept(id,frame.optString("url"),frame.optLong("at"),System.currentTimeMillis(),
                        SystemClock.elapsedRealtime());
        if (accepted) {
            // Main offers Review even without notification permission.
            try { notifyPage(c,id); } catch (RuntimeException disabled) { /* In-app review remains available. */ }
            timer.postDelayed(() -> inbox.pending(SystemClock.elapsedRealtime()), HandoffLink.LIFETIME);
        }
        Link.send(Bridge.message("handoffResult","id",id,"ok",accepted));
    }

    private static Intent intent(Context c, String id) {
        return new Intent(c,HandoffPage.class).putExtra("id",id).setAction("local.galaxylink.REVIEW." + id);
    }
    static void review(Activity activity) {
        String id = inbox.pending(SystemClock.elapsedRealtime());
        if (id != null && enabled(activity)) activity.startActivity(intent(activity,id));
    }
    static void dismiss(Context c, String id) {
        if (id != null && id.equals(inbox.pending(SystemClock.elapsedRealtime()))) clear(c);
    }
    private static void clear(Context c) {
        inbox.clear();
        try { c.getSystemService(NotificationManager.class).cancel(NOTICE); }
        catch (RuntimeException ignored) {}
    }
    private static void notifyPage(Context c, String id) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL,"Web handoff",NotificationManager.IMPORTANCE_DEFAULT);
        channel.setSound(null,null);
        manager.createNotificationChannel(channel);
        PendingIntent tap = PendingIntent.getActivity(c,NOTICE,intent(c,id),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_CANCEL_CURRENT);
        Notification n = new Notification.Builder(c,CHANNEL).setSmallIcon(R.drawable.tile)
                .setContentTitle("Continue from your Mac")
                .setContentText("Tap to review a webpage in Galaxy Link.")
                .setVisibility(Notification.VISIBILITY_PRIVATE).setTimeoutAfter(HandoffLink.LIFETIME)
                .setContentIntent(tap).setAutoCancel(true).build();
        manager.notify(NOTICE,n);
    }
}
