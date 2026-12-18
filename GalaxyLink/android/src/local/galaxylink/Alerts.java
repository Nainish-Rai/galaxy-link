package local.galaxylink;

import android.app.*;
import android.content.*;
import android.os.*;
import android.service.notification.*;
import java.util.*;

public final class Alerts extends NotificationListenerService {
    private final Handler timer=new Handler(Looper.getMainLooper());
    private final Runnable update=new Runnable() {
        public void run() { Bridge.stateChanged(Alerts.this); timer.postDelayed(this,60000); }
    };
    private final Map<String,String> sent=new LinkedHashMap<String,String>() {
        protected boolean removeEldestEntry(Map.Entry<String,String> e) { return size()>256; }
    };
    public void onListenerConnected() {
        Bridge.listening=true;
        PhoneReplies.start(this);
        Bridge.start(this);
        PhoneMedia.start(this);
        PhoneCalls.start(this);
        timer.removeCallbacks(update);
        update.run();
    }
    public void onListenerDisconnected() {
        timer.removeCallbacks(update);
        Bridge.listening=false;
        PhoneReplies.stop(this);
        PhoneMedia.stop();
        PhoneCalls.stop();
        Bridge.stateChanged(this);
        sent.clear();
    }
    public void onDestroy() { onListenerDisconnected(); super.onDestroy(); }
    private static String clean(CharSequence s) {
        if (s==null) return "";
        return s.subSequence(0,Math.min(s.length(),240)).toString().trim();
    }
    static String preview(Context c, StatusBarNotification sbn) {
        if (!android.os.Process.myUserHandle().equals(sbn.getUser())) return null;
        Notification n=sbn.getNotification();
        String pkg=sbn.getPackageName();
        if (pkg.equals(c.getPackageName()) || pkg.equals("android") || pkg.equals("com.android.systemui") ||
            pkg.matches("(?i).*(authenticator|password|bitwarden|banking|keepass|authy|wallet|otp).*") ||
            n.visibility==Notification.VISIBILITY_SECRET || sbn.isOngoing() ||
            (n.flags & (Notification.FLAG_GROUP_SUMMARY|Notification.FLAG_FOREGROUND_SERVICE))!=0 ||
            n.extras==null || "transport".equals(n.category) || Notification.CATEGORY_CALL.equals(n.category)) return null;
        String title=clean(n.extras.getCharSequence(Notification.EXTRA_TITLE));
        String text=clean(n.extras.getCharSequence(Notification.EXTRA_TEXT));
        if (title.isEmpty() && text.isEmpty()) return null;
        String body=title+(title.isEmpty()||text.isEmpty()?"":" — ")+text;
        return Bridge.enabled(c,"preview") && Bridge.allowed(body) ? body : "New notification";
    }
    public void onNotificationPosted(StatusBarNotification sbn) {
        PhoneCalls.posted(sbn);
        if (Notification.CATEGORY_CALL.equals(sbn.getNotification().category)) {
            if (sbn.getUser().equals(android.os.Process.myUserHandle()) &&
                    (sbn.getNotification().flags & Notification.FLAG_GROUP_SUMMARY)==0)
                PhoneFinder.stop(this);
        }
        if (!Link.connected() || !Bridge.enabled(this,"sync") || !Bridge.enabled(this,"alerts")) return;
        String id=Bridge.digest(sbn.getKey());
        String body=preview(this,sbn);
        if (body==null) { retract(id); return; }
        String pkg=sbn.getPackageName();
        String app=pkg;
        try { app=getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg,0)).toString(); }
        catch (Exception ignored) {}
        String token=PhoneReplies.offer(this,sbn,id,body);
        String hash=Bridge.digest(body+"\n"+token);
        if (hash.equals(sent.get(id))) return;
        // JSONObject.put with null removes the key for ordinary notifications.
        if (Link.send(Bridge.message("notice","id",id,"title",app,"body",body,"replyToken",token)))
            sent.put(id,hash);
        else PhoneReplies.remove(id);
    }
    public void onNotificationRemoved(StatusBarNotification sbn) {
        PhoneCalls.removed(sbn);
        retract(Bridge.digest(sbn.getKey()));
    }
    private void retract(String id) {
        PhoneReplies.remove(id);
        if (sent.remove(id)!=null && Link.connected()) Link.send(Bridge.message("remove","id",id));
    }
}
