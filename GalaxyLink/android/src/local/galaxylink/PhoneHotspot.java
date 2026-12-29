package local.galaxylink;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import org.json.JSONObject;

final class PhoneHotspot {
    private static final int NOTICE = 7284;
    private static final String CHANNEL = "hotspot-request";
    private static final HotspotRequest request = new HotspotRequest();
    private static final Handler main = new Handler(Looper.getMainLooper());

    static boolean enabled(Context c) {
        return Bridge.v2 && Bridge.enabled(c,"sync") && Bridge.enabled(c,"hotspot");
    }
    private static Object route(Context c) { return enabled(c) ? Link.sessionKey() : null; }
    private static String current(Context c) {
        return request.active(SystemClock.elapsedRealtime(),route(c));
    }
    static boolean pending(Context c) { return current(c) != null; }
    private static void cancelNotification(Context c) {
        try { c.getSystemService(NotificationManager.class).cancel(NOTICE); }
        catch (RuntimeException ignored) {}
    }
    static void stateChanged(Context c) {
        if (request.clearIfInvalid(SystemClock.elapsedRealtime(),route(c))) cancelNotification(c);
    }
    private static void report(String id, String reason) {
        Link.send(Bridge.message("hotspotResult","id",id,"reason",reason));
    }
    static void receive(Context context, JSONObject frame) {
        if (!"hotspot".equals(frame.opt("kind")) || frame.length()!=3 ||
                !(frame.opt("id") instanceof String) ||
                !(frame.opt("at") instanceof Long || frame.opt("at") instanceof Integer)) return;
        Context c = context.getApplicationContext();
        String id = frame.optString("id");
        if (!enabled(c)) { report(id,"denied"); return; }
        String state = request.accept(id,frame.optLong("at"),System.currentTimeMillis(),
                SystemClock.elapsedRealtime(),route(c));
        if ("waiting".equals(state)) {
            try { notifyPhone(c,id); } catch (RuntimeException blocked) { /* Main also has a button. */ }
            main.postDelayed(() -> stateChanged(c),HotspotRequest.LIFETIME);
        }
        report(id,state);
    }

    private static Intent reviewIntent(Context c,String id) {
        return new Intent(c,HotspotActivity.class).setAction("local.galaxylink.HOTSPOT."+id)
                .putExtra("id",id);
    }
    private static void notifyPhone(Context c,String id) {
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL,"Hotspot requests",NotificationManager.IMPORTANCE_DEFAULT);
        channel.setSound(null,null);
        manager.createNotificationChannel(channel);
        PendingIntent tap=PendingIntent.getActivity(c,NOTICE,reviewIntent(c,id),PendingIntent.FLAG_IMMUTABLE);
        manager.notify(NOTICE,new Notification.Builder(c,CHANNEL).setSmallIcon(R.drawable.tile)
                .setContentTitle("Your Mac needs a hotspot")
                .setContentText("Tap to open Mobile Hotspot settings. Carrier data rates may apply.")
                .setContentIntent(tap).setAutoCancel(true).setTimeoutAfter(HotspotRequest.LIFETIME)
                .setVisibility(Notification.VISIBILITY_PRIVATE).build());
    }

    static void review(Activity a) {
        String id=current(a);
        if (id!=null) a.startActivity(reviewIntent(a,id));
    }
    static boolean open(Activity a, String id) {
        if (!Bridge.unlocked(a) || !request.consume(id,SystemClock.elapsedRealtime(),route(a))) return false;
        cancelNotification(a);
        // Samsung's specific Wi-Fi hotspot screen, then progressively broader
        // Android settings pages. Opening a page does not turn on mobile data.
        for (String action : new String[]{"com.android.settings.WIFI_TETHER_SETTINGS",
                "android.settings.TETHER_SETTINGS",Settings.ACTION_WIRELESS_SETTINGS,Settings.ACTION_SETTINGS}) {
            try {
                a.startActivity(new Intent(action).setPackage("com.android.settings"));
                report(id,"opened");
                return true;
            } catch (ActivityNotFoundException | SecurityException unavailable) { /* try next page */ }
        }
        report(id,"failed");
        return false;
    }
}
