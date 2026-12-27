package local.galaxylink;

import android.app.*;
import android.os.*;
import android.service.notification.*;

public final class Alerts extends NotificationListenerService {
    private final Handler timer=new Handler(Looper.getMainLooper());
    private final Runnable update=new Runnable() {
        public void run() { Bridge.stateChanged(Alerts.this); timer.postDelayed(this,60000); }
    };
    public void onListenerConnected() {
        Bridge.listening=true;
        Bridge.start(this);
        PhoneMedia.start(this);
        PhoneCalls.start(this);
        timer.removeCallbacks(update);
        update.run();
    }
    public void onListenerDisconnected() {
        timer.removeCallbacks(update);
        Bridge.listening=false;
        PhoneMedia.stop();
        PhoneCalls.stop();
        Bridge.stateChanged(this);
        Core.call(Core.NOTICE_CLEAR);
    }
    public void onDestroy() { onListenerDisconnected(); super.onDestroy(); }
    private static String head(CharSequence s) {
        return s==null ? "" : s.subSequence(0,Math.min(s.length(),240)).toString();
    }
    public void onNotificationPosted(StatusBarNotification sbn) {
        PhoneCalls.posted(sbn);
        Notification n=sbn.getNotification();
        boolean mine=sbn.getUser().equals(android.os.Process.myUserHandle());
        if (Notification.CATEGORY_CALL.equals(n.category)) {
            if (mine && (n.flags & Notification.FLAG_GROUP_SUMMARY)==0) PhoneFinder.stop(this);
            return;
        }
        if (!mine || n.extras==null || !Link.connected() || !Bridge.enabled(this,"sync") || !Bridge.enabled(this,"alerts")) return;
        String pkg=sbn.getPackageName();
        if (!Core.call(Core.ALERT_ALLOWED, pkg, getPackageName(), n.visibility==Notification.VISIBILITY_SECRET,
                sbn.isOngoing(), (n.flags & (Notification.FLAG_GROUP_SUMMARY|Notification.FLAG_FOREGROUND_SERVICE))!=0,
                "transport".equals(n.category)).flag()) return;
        String app=pkg;
        try { app=getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg,0)).toString(); }
        catch (Exception ignored) {}
        byte[] frame=Core.call(Core.NOTICE, sbn.getKey(), app, head(n.extras.getCharSequence(Notification.EXTRA_TITLE)),
                head(n.extras.getCharSequence(Notification.EXTRA_TEXT)), Bridge.enabled(this,"preview")).bytes();
        if (frame.length>0 && Link.send(frame)) Core.call(Core.NOTICE_QUEUED);
    }
    public void onNotificationRemoved(StatusBarNotification sbn) {
        PhoneCalls.removed(sbn);
        byte[] frame=Core.call(Core.NOTICE_REMOVED, sbn.getKey()).bytes();
        if (frame.length>0 && Link.connected()) Link.send(frame);
    }
}
