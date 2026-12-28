package local.galaxylink;

import android.app.Notification;
import android.content.Context;
import android.os.*;
import android.service.notification.StatusBarNotification;
import android.view.*;
import android.widget.*;
import java.util.TimeZone;

/**
 * Collects the text that delivery and ride apps show in their notifications. `delivery.blood` reads the
 * order's stage and arrival from it, and only those leave the phone. Main thread only.
 */
final class PhoneDeliveries {
    private static final int LIMIT = 4096;
    private static Alerts listener;

    private static boolean enabled(Context c) { return Bridge.enabled(c,"deliveries"); }
    private static boolean ready(Context c) {
        return Bridge.enabled(c,"sync") && Bridge.enabled(c,"alerts") && Link.supportsDeliveries();
    }

    static void start(Alerts service) {
        listener = service;
        if (enabled(service)) scan();
    }
    static void stop() { listener = null; }
    static void changed(boolean on) {
        Core.call(Core.DELIVERIES_CLEAR);
        if (on) scan();
    }
    /** Orders already on their way before this app was listening. */
    private static void scan() {
        if (listener == null) return;
        try { for (StatusBarNotification event : listener.getActiveNotifications()) if (event != null) posted(listener,event); }
        catch (RuntimeException unavailable) { /* The next update brings it. */ }
    }

    static void posted(Context c, StatusBarNotification event) {
        Notification n = event.getNotification();
        if (n.extras == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0 || !enabled(c)
                || !android.os.Process.myUserHandle().equals(event.getUser())
                || !Core.call(Core.IS_SHOP,event.getPackageName()).flag()) return;
        long now = System.currentTimeMillis();
        long[] countdown = {0};
        StringBuilder text = new StringBuilder();
        for (String key : new String[]{Notification.EXTRA_TITLE,Notification.EXTRA_TITLE_BIG,Notification.EXTRA_TEXT,Notification.EXTRA_BIG_TEXT,
                Notification.EXTRA_SUB_TEXT,Notification.EXTRA_INFO_TEXT,Notification.EXTRA_SUMMARY_TEXT,"android.shortCriticalText"})
            add(text,n.extras.getCharSequence(key));
        CharSequence[] lines = n.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null) for (CharSequence line : lines) add(text,line);
        if (n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
            countdown[0] = n.when;
        for (RemoteViews layout : new RemoteViews[]{n.contentView,n.bigContentView}) {
            if (layout == null) continue;
            // The app's own layout, drawn off screen and only read.
            try { read(layout.apply(c.getApplicationContext(),new FrameLayout(c)),text,now,countdown); }
            catch (RuntimeException | LinkageError unusable) { /* The plain text may still say enough. */ }
        }
        boolean ride = Core.call(Core.IS_RIDE,event.getPackageName()).flag();
        byte[] frame = Core.call(Core.DELIVERY,event.getKey(),event.getPackageName(),ride,event.isOngoing(),text.toString(),countdown[0],now,
                (long)TimeZone.getDefault().getOffset(now),Bridge.fresh()).bytes();
        if (!ride || Link.supportsExtras()) send(c,frame);
    }
    static void removed(Context c, StatusBarNotification event) {
        send(c,Core.call(Core.DELIVERY_REMOVED,event.getKey()).bytes());
    }
    /** Tells a Mac that just connected about every order. */
    static void publish(Context c) {
        if (!ready(c)) return;
        Core.Reply all = Core.call(Core.DELIVERIES,Bridge.fresh(),Link.supportsExtras());
        for (long n = all.number(); n > 0; n--) if (!Link.send(all.bytes(),"deliveries")) return;
    }

    private static void send(Context c, byte[] frame) {
        if (frame.length > 0 && ready(c)) Link.send(frame,"deliveries");
    }
    private static void add(StringBuilder out, CharSequence s) {
        if (s == null || s.length() == 0 || out.length() >= LIMIT) return;
        out.append(s,0,Math.min(s.length(),LIMIT-out.length())).append('\n');
    }
    private static void read(View view, StringBuilder out, long now, long[] countdown) {
        if (view.getVisibility() != View.VISIBLE) return;
        if (view instanceof Chronometer) {
            Chronometer clock = (Chronometer)view;
            if (clock.isCountDown()) countdown[0] = now + clock.getBase() - SystemClock.elapsedRealtime();
        } else if (view instanceof TextView) add(out,((TextView)view).getText());
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)view;
            for (int i = 0; i < group.getChildCount(); i++) read(group.getChildAt(i),out,now,countdown);
        }
    }
}
