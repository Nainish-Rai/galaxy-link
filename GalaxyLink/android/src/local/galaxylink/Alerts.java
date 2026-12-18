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
    private static final class Mirror {
        final String hash;
        final long posted;
        boolean removed;
        Mirror(String hash, long posted) { this.hash=hash; this.posted=posted; }
    }
    private final Map<String,Mirror> sent=new LinkedHashMap<String,Mirror>() {
        protected boolean removeEldestEntry(Map.Entry<String,Mirror> e) { return size()>256; }
    };
    public void onListenerConnected() {
        Bridge.listening=true;
        PhoneReplies.start(this);
        PhoneDismiss.start(this);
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
        PhoneDismiss.stop(this);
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
    private static String family(String pkg) {
        switch (pkg) {
            case "com.whatsapp": return "whatsapp";
            case "com.Slack": return "slack";
            case "com.google.android.gm": return "gmail";
            default: return null;
        }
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
        String dismiss=PhoneDismiss.offer(this,sbn,id);
        String family=Bridge.v2 ? family(pkg) : null;
        String hash=Bridge.digest(body+"\n"+token+"\n"+dismiss+"\n"+family);
        Mirror previous=sent.get(id);
        if (previous!=null && !previous.removed && hash.equals(previous.hash)) return;
        // JSONObject.put with null removes the key for ordinary notifications.
        if (Link.send(Bridge.message("notice","id",id,"title",app,"body",body,"replyToken",token,
                "dismissToken",dismiss,"family",family)))
            sent.put(id,new Mirror(hash,sbn.getPostTime()));
        else retract(id);
    }
    public void onNotificationRemoved(StatusBarNotification sbn) {
        PhoneCalls.removed(sbn);
        String id=Bridge.digest(sbn.getKey());
        Mirror current=sent.get(id);
        if (current==null || current.posted<=sbn.getPostTime()) retract(id);
    }
    private void retract(String id) {
        PhoneReplies.remove(id);
        PhoneDismiss.remove(id);
        Mirror current=sent.get(id);
        if (current==null) return;
        current.removed=true;
        flushRemovals();
    }
    // A radio change can coincide with a dismissal. Retain only an opaque
    // removal marker, never a message or a command for a future phone session.
    void flushRemovals() {
        if (!Link.connected()) return;
        Iterator<Map.Entry<String,Mirror>> entries=sent.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<String,Mirror> entry=entries.next();
            if (!entry.getValue().removed) continue;
            if (!Link.send(Bridge.message("remove","id",entry.getKey()))) return;
            entries.remove();
        }
    }
}
