package local.galaxylink;

import android.app.*;
import android.content.Context;
import android.os.*;
import android.service.notification.StatusBarNotification;

/** Offers new messages to `codes.blood`, which sends a login code and nothing else. Off by default. */
final class PhoneCodes {
    private static final long NEW = 120_000;
    private static final int LIMIT = 2000;

    /**
     * Since Android 15 the system blanks codes in notifications for ordinary listeners. The owner can
     * lift that for one app over USB, which this reads back.
     */
    static boolean allowed(Context c) {
        if (Build.VERSION.SDK_INT < 35) return true;
        try {
            return c.getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow("android:receive_sensitive_notifications",
                    android.os.Process.myUid(),c.getPackageName()) == AppOpsManager.MODE_ALLOWED;
        } catch (RuntimeException unknown) { return false; }
    }

    static void posted(Context c, StatusBarNotification event) {
        Notification n = event.getNotification();
        if (!Bridge.enabled(c,"codes") || !Bridge.enabled(c,"sync") || !Link.supportsExtras() || n.extras == null || event.isOngoing()
                || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0 || event.getPackageName().equals(c.getPackageName())
                || !android.os.Process.myUserHandle().equals(event.getUser())) return;
        long now = System.currentTimeMillis();
        if (now - event.getPostTime() > NEW || Core.call(Core.IS_SHOP,event.getPackageName()).flag()) return;
        CharSequence text = latest(n.extras);
        if (text == null || text.length() == 0 || text.length() > LIMIT) return;
        CharSequence from = n.extras.getCharSequence(Notification.EXTRA_TITLE);
        byte[] frame = Core.call(Core.CODE,from == null ? "" : from.toString(),text.toString(),now,Bridge.fresh()).bytes();
        if (frame.length > 0) Link.send(frame);
    }

    /** Only the newest message of a conversation, so an older code cannot win. */
    private static CharSequence latest(Bundle extras) {
        try {
            Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (messages != null && messages.length > 0 && messages[messages.length - 1] instanceof Bundle) {
                CharSequence text = ((Bundle)messages[messages.length - 1]).getCharSequence("text");
                if (text != null) return text;
            }
        } catch (RuntimeException malformed) { /* Another app wrote these. */ }
        CharSequence big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        return big != null ? big : extras.getCharSequence(Notification.EXTRA_TEXT);
    }
}
