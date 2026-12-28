package local.galaxylink;

import android.app.*;
import android.os.Process;
import android.service.notification.*;
import java.util.List;

/** The bound listener. `alerts.blood` decides what is forwarded and remembers what the Mac shows. */
public final class Alerts extends NotificationListenerService {
    private static final int LONG = 8192;
    private boolean bound;
    public void onListenerConnected() {
        if (bound) return;
        bound=true;
        Bridge.listening=true;
        AlertActions.start(this);
        Bridge.start(this);
        Bridge.listenerChanged(this);
        PhoneMedia.start(this);
        PhoneCalls.start(this);
        PhoneDeliveries.start(this);
    }
    public void onListenerDisconnected() {
        if (!bound) return;
        bound=false;
        Bridge.listening=false;
        AlertActions.stop(this);
        Bridge.listenerChanged(this);
        PhoneMedia.stop();
        PhoneCalls.stop();
        PhoneDeliveries.stop();
    }
    public void onDestroy() { onListenerDisconnected(); super.onDestroy(); }

    public void onNotificationPosted(StatusBarNotification sbn) {
        PhoneCalls.posted(sbn);
        PhoneDeliveries.posted(this,sbn);
        PhoneCodes.posted(this,sbn);
        Notification n=sbn.getNotification();
        if (Notification.CATEGORY_CALL.equals(n.category) && sbn.getUser().equals(Process.myUserHandle()) &&
                (n.flags & Notification.FLAG_GROUP_SUMMARY)==0) PhoneFinder.stop(this);
        if (!Link.connected() || !Bridge.enabled(this,"sync") || !Bridge.enabled(this,"alerts")) return;
        List<Object> facts=AlertActions.now(this);
        facts.add(sbn.isOngoing() ? "" : label(sbn.getPackageName()));
        read(sbn,facts,false);
        facts.add(Bridge.fresh());
        facts.add(Bridge.fresh());
        byte[] frame=Core.call(Core.NOTICE,facts.toArray()).bytes();
        if (frame.length>0) Core.call(Core.NOTICE_SENT,Link.send(frame));
        flushRemovals();
    }
    public void onNotificationRemoved(StatusBarNotification sbn) {
        PhoneCalls.removed(sbn);
        PhoneDeliveries.removed(this,sbn);
        Core.call(Core.NOTICE_REMOVED,sbn.getKey(),sbn.getPostTime());
        flushRemovals();
    }
    // A radio change can coincide with a dismissal. Blood retains only an opaque
    // removal marker, never a message or a command for a future phone session.
    void flushRemovals() {
        if (!Link.connected()) return;
        for (byte[] frame; (frame=Core.call(Core.WITHDRAWAL).bytes()).length>0;) {
            if (!Link.send(frame,"alerts")) return;
            Core.call(Core.WITHDRAWN);
        }
    }

    // An ongoing notification is never forwarded, so its label is not worth a lookup.
    private String label(String pkg) {
        try { return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg,0)).toString(); }
        catch (Exception unknown) { return pkg; }
    }

    /** Adds one notification in the order `read_post` in `ops.blood` reads it. */
    static void read(StatusBarNotification sbn, List<Object> out, boolean everyIntent) {
        Notification n=sbn.getNotification();
        CharSequence title=n.extras==null ? null : n.extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text=n.extras==null ? null : n.extras.getCharSequence(Notification.EXTRA_TEXT);
        out.add(sbn.getKey());
        out.add(sbn.getPackageName());
        out.add(n.visibility==Notification.VISIBILITY_SECRET);
        out.add(sbn.isOngoing());
        out.add((n.flags & (Notification.FLAG_GROUP_SUMMARY|Notification.FLAG_FOREGROUND_SERVICE))!=0);
        out.add("transport".equals(n.category));
        out.add(n.extras!=null && !Notification.CATEGORY_CALL.equals(n.category) && Process.myUserHandle().equals(sbn.getUser()));
        out.add(sbn.getPackageName().equals(sbn.getOpPkg()));
        out.add((n.flags & Notification.FLAG_LOCAL_ONLY)!=0);
        out.add(sbn.isClearable());
        out.add(sbn.getUid());
        out.add(sbn.getPostTime());
        out.add(n.when);
        add(title,out);
        add(text,out);
        out.add((title!=null && title.length()>LONG) || (text!=null && text.length()>LONG));
        int count=out.size(), found=0;
        out.add(0);
        if (n.actions!=null) try {
            for (Notification.Action action : n.actions)
                if (action!=null && AlertActions.read(sbn,action,out,everyIntent)) found++;
        } catch (RuntimeException unavailable) {
            out.subList(count+1,out.size()).clear();
            found=0;
        }
        out.set(count,found);
    }
    private static void add(CharSequence s, List<Object> out) {
        out.add(s!=null);
        out.add(s==null ? "" : s.subSequence(0,Math.min(s.length(),LONG)).toString());
    }
}
