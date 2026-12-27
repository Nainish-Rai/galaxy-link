package local.galaxylink;

import android.app.*;
import android.content.*;
import android.os.*;
import android.widget.Toast;
import java.nio.charset.StandardCharsets;

/**
 * Main thread only. `handoff.blood` keeps the accepted page in memory. It is never in notification
 * extras or preferences.
 */
final class Handoff {
    private static final int NOTICE = 7232;
    private static final String CHANNEL = "web-handoff";
    private static final Handler timer = new Handler(Looper.getMainLooper());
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
            if (Core.call(CoreShare.HANDOFF_GIVE_UP, "").flag()) toast(c, "Connection changed. Check your Mac.");
            if (!enabled(c) && pending()) clear(c);
        }
    }
    private static String waiting() {
        return Core.call(CoreShare.HANDOFF_PENDING, SystemClock.elapsedRealtime()).text();
    }
    static boolean pending() { return !waiting().isEmpty(); }
    static HandoffLink page(Context c, String id) {
        return enabled(c) ? HandoffLink.read(Core.call(CoreShare.HANDOFF_PAGE, id, SystemClock.elapsedRealtime())) : null;
    }
    private static void toast(Context c, String message) {
        Toast.makeText(c.getApplicationContext(), message, Toast.LENGTH_SHORT).show();
    }
    static void send(Context context, HandoffLink link) {
        Context c = context.getApplicationContext();
        if (!available(c) || !Bridge.unlocked(c)) { toast(c, "Connect to your Mac first."); return; }
        if (Core.call(CoreShare.HANDOFF_WAITING).flag()) { toast(c,"Waiting for your Mac."); return; }
        String id = Bridge.fresh();
        if (!Link.send(Core.call(CoreShare.HANDOFF_SEND, id, link.url, System.currentTimeMillis()).bytes())) {
            toast(c, "Couldn’t send this webpage.");
            return;
        }
        Core.call(CoreShare.HANDOFF_SENT, id);
        timer.postDelayed(() -> {
            if (Core.call(CoreShare.HANDOFF_GIVE_UP, id).flag()) toast(c, "No confirmation. Check your Mac.");
        }, 15000);
    }

    static void receive(Context context, byte[] line) {
        Context c = context.getApplicationContext();
        if (!Link.connected()) return;
        String text = new String(line, StandardCharsets.UTF_8);
        Core.Reply r = Core.call(CoreShare.HANDOFF, available(c), System.currentTimeMillis(),
                SystemClock.elapsedRealtime(), HandoffLink.normal(text));
        int outcome = (int)r.number();
        if (outcome == 1) {
            toast(c, r.flag() ? "Ready in the Galaxy Link menu on your Mac."
                    : "Check Handoff or dismiss the previous page on your Mac.");
        } else if (outcome == 2) {
            boolean accepted = r.flag();
            String id = r.text();
            if (accepted) {
                // Main offers Review even without notification permission.
                try { notifyPage(c,id); } catch (RuntimeException disabled) { /* In-app review remains available. */ }
                timer.postDelayed(Handoff::pending, HandoffLink.LIFETIME);
            }
            Link.send(r.bytes());
        }
    }

    private static Intent intent(Context c, String id) {
        return new Intent(c,HandoffPage.class).putExtra("id",id).setAction("local.galaxylink.REVIEW." + id);
    }
    static void review(Activity activity) {
        String id = waiting();
        if (!id.isEmpty() && enabled(activity)) activity.startActivity(intent(activity,id));
    }
    static void dismiss(Context c, String id) {
        if (id != null && !id.isEmpty() && id.equals(waiting())) clear(c);
    }
    private static void clear(Context c) {
        Core.call(CoreShare.HANDOFF_CLEAR);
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
