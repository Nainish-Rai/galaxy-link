package local.galaxylink;

import android.app.NotificationManager;
import android.content.*;
import android.hardware.camera2.*;
import android.media.AudioManager;
import android.os.*;

/** Do Not Disturb, sound mode, media volume and flashlight for the Mac. Main thread only. */
final class PhoneToggles {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Watch watch;
    private static String torchCamera;
    private static boolean torch;

    private static boolean enabled(Context c) {
        return Bridge.enabled(c,"sync") && Bridge.enabled(c,"toggles") && Link.supportsExtras();
    }
    static boolean policy(Context c) { return c.getSystemService(NotificationManager.class).isNotificationPolicyAccessGranted(); }

    /** Listens only while a Mac that can use it is connected. */
    private static final class Watch extends BroadcastReceiver {
        final Context app;
        final CameraManager cameras;
        final CameraManager.TorchCallback light = new CameraManager.TorchCallback() {
            @Override public void onTorchModeChanged(String camera, boolean on) {
                if (!camera.equals(torchCamera) || torch == on) return;
                torch = on;
                soon();
            }
        };
        final Runnable tell = this::tell;
        Watch(Context app) { this.app = app; cameras = app.getSystemService(CameraManager.class); }
        private void tell() { if (watch == this) publish(app); }
        /** One swipe on a slider makes many changes. */
        void soon() { main.removeCallbacks(tell); main.postDelayed(tell,250); }
        @Override public void onReceive(Context c, Intent intent) { if (watch == this) soon(); }
    }

    static void stateChanged(Context context) {
        Context c = context.getApplicationContext();
        boolean on = enabled(c);
        if (on && watch == null) {
            Watch next = new Watch(c);
            IntentFilter filter = new IntentFilter(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED);
            filter.addAction(NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED);
            filter.addAction(AudioManager.RINGER_MODE_CHANGED_ACTION);
            filter.addAction("android.media.VOLUME_CHANGED_ACTION");
            if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(next,filter,Context.RECEIVER_EXPORTED);
            else c.registerReceiver(next,filter);
            watch = next;
            torchCamera = camera(next.cameras);
            if (torchCamera != null) next.cameras.registerTorchCallback(next.light,main);
        } else if (!on && watch != null) {
            Watch old = watch;
            watch = null;
            main.removeCallbacks(old.tell);
            try { old.app.unregisterReceiver(old); } catch (RuntimeException gone) { /* Already unregistered. */ }
            old.cameras.unregisterTorchCallback(old.light);
        }
        if (on) publish(c);
    }

    private static String camera(CameraManager cameras) {
        try {
            for (String id : cameras.getCameraIdList()) {
                CameraCharacteristics about = cameras.getCameraCharacteristics(id);
                Integer facing = about.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(about.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)) && facing != null
                        && facing == CameraCharacteristics.LENS_FACING_BACK) return id;
            }
        } catch (CameraAccessException | RuntimeException unavailable) { /* No flashlight to offer. */ }
        return null;
    }

    static void publish(Context c) {
        if (!enabled(c)) return;
        AudioManager audio = c.getSystemService(AudioManager.class);
        int most = Math.max(1,audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        int volume = Math.round(audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / most);
        int filter = c.getSystemService(NotificationManager.class).getCurrentInterruptionFilter();
        Link.send(Core.call(Core.TOGGLES,Bridge.fresh(),filter > NotificationManager.INTERRUPTION_FILTER_ALL,policy(c),
                audio.getRingerMode(),volume,torch,torchCamera != null).bytes(),"toggles");
    }

    static void receive(Context context, byte[] line) {
        Context c = context.getApplicationContext();
        Core.Reply r = Core.call(Core.TOGGLE,line,enabled(c),System.currentTimeMillis(),SystemClock.elapsedRealtime());
        int kind = (int)r.number();
        if (kind == 0) return;
        String id = r.text(), what = r.text();
        String result = kind == 1 ? what : apply(c,what,(int)r.number());
        Link.send(Core.call(Core.TOGGLE_RESULT,id,result).bytes());
        if (watch != null) watch.soon();
    }

    private static String apply(Context c, String what, int value) {
        try {
            AudioManager audio = c.getSystemService(AudioManager.class);
            switch (what) {
                case "dnd":
                    if (!policy(c)) return "denied";
                    c.getSystemService(NotificationManager.class).setInterruptionFilter(value == 1
                            ? NotificationManager.INTERRUPTION_FILTER_PRIORITY : NotificationManager.INTERRUPTION_FILTER_ALL);
                    return "done";
                case "ringer":
                    // Android ties silent mode to Do Not Disturb.
                    if (!policy(c) && (value == AudioManager.RINGER_MODE_SILENT || audio.getRingerMode() == AudioManager.RINGER_MODE_SILENT))
                        return "denied";
                    audio.setRingerMode(value);
                    return "done";
                case "volume":
                    int most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC,Math.round(value * most / 100f),0);
                    return "done";
                case "torch":
                    if (torchCamera == null) return "failed";
                    c.getSystemService(CameraManager.class).setTorchMode(torchCamera,value == 1);
                    return "done";
                default: return "failed";
            }
        } catch (SecurityException refused) { return "denied"; }
        catch (CameraAccessException | RuntimeException busy) { return "failed"; }
    }
}
