package local.galaxylink;

import android.app.*;
import android.content.*;
import android.graphics.drawable.Icon;
import android.media.*;
import android.os.*;
import java.util.UUID;

/** A single, bounded find session. All commands and cleanup run on the main thread. */
public final class PhoneFinder implements Runnable {
    private static final String CHANNEL = "find-phone";
    private static final int NOTICE = 7231;
    private static final String STOP = "local.galaxylink.STOP_FIND";
    static final int RATE = 22050, PERIODS = 15, DURATION_MS = PERIODS * 2000;
    private static PhoneFinder active;
    private static String lastTarget = "";

    private final Context app;
    private final String target;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final long deadline = SystemClock.elapsedRealtime() + DURATION_MS;
    private final AudioManager audio;
    private final NotificationManager notifications;
    private AudioTrack track;
    private Vibrator vibration;
    private PowerManager.WakeLock wake;

    private PhoneFinder(Context c, String target) {
        app = c.getApplicationContext();
        this.target = target;
        audio = app.getSystemService(AudioManager.class);
        notifications = app.getSystemService(NotificationManager.class);
    }

    static boolean isRinging() { return active != null; }

    private static boolean enabled(Context c) {
        return Bridge.enabled(c, "sync") && Bridge.enabled(c, "find");
    }

    static void publish(Context c) {
        if (Link.connected()) Link.send(Bridge.message("finder", "enabled", enabled(c),
                "ringing", isRinging(), "target", active == null ? "" : active.target));
    }

    // A delayed Start cannot extend a ring, and a stale Stop cannot silence a newer one.
    static String validate(String action, String target, boolean enabled, String current, String previous) {
        if (target == null || target.length() != 36) return "Invalid find request";
        try {
            if (!UUID.fromString(target).toString().equalsIgnoreCase(target)) return "Invalid find request";
        } catch (IllegalArgumentException e) { return "Invalid find request"; }
        if ("stopRing".equals(action))
            return target.equalsIgnoreCase(current) ? null : "That ring has ended";
        if (!"ring".equals(action)) return "Unknown find request";
        if (!enabled) return "Find My Phone is off";
        if (current != null) return "Phone is already ringing";
        if (target.equalsIgnoreCase(previous)) return "That ring has ended";
        return null;
    }

    static String command(Context c, String action, String target) {
        String error = validate(action, target, enabled(c), active == null ? null : active.target, lastTarget);
        if (error != null) { publish(c); return error; }
        if ("stopRing".equals(action)) { stop(c); return null; }
        try {
            PhoneFinder session = new PhoneFinder(c, target);
            String blocked = session.blockedReason();
            if (blocked != null) return blocked;
            active = session;
            lastTarget = target;
            session.begin();
            publish(c);
            return null;
        } catch (RuntimeException e) {
            stop(c);
            return "Phone could not start the alert";
        }
    }

    private String blockedReason() {
        return blockedReason(audio.getMode(), notifications.getCurrentInterruptionFilter());
    }

    static String blockedReason(int mode, int filter) {
        if (mode != AudioManager.MODE_NORMAL) return "Phone audio is in use";
        if (filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != NotificationManager.INTERRUPTION_FILTER_ALARMS) return "Do Not Disturb is on";
        return null;
    }

    private void begin() {
        wake = app.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GalaxyLink:Find");
        wake.acquire(DURATION_MS + 2000);
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
        if (audio.getStreamVolume(AudioManager.STREAM_ALARM) > 0 &&
                !audio.isStreamMute(AudioManager.STREAM_ALARM)) {
            short[] sound = chime();
            track = new AudioTrack.Builder().setAudioAttributes(attributes)
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(sound.length * 2).setTransferMode(AudioTrack.MODE_STATIC).build();
            if (track.write(sound, 0, sound.length) != sound.length ||
                    track.setLoopPoints(0, sound.length, PERIODS - 1) != AudioTrack.SUCCESS)
                throw new IllegalStateException();
            track.play();
        }
        try { vibrate(attributes); }
        catch (RuntimeException e) { if (track == null) throw e; }
        if (track == null && vibration == null) throw new IllegalStateException();
        // The paired Mac and in-app Stop remain available without notification access.
        try { showStop(); } catch (RuntimeException ignored) {}
        timer.postDelayed(this, 500);
    }

    // Finite audio and vibration sequences cap the duration even if a callback stalls.
    static short[] chime() {
        short[] samples = new short[RATE * 2];
        for (int n = 0; n < 3; n++) {
            double pitch = n == 0 ? 784 : n == 1 ? 988 : 1175;
            int start = n * RATE / 3;
            for (int i = 0; i < RATE / 4; i++) {
                double seconds = (double) i / RATE;
                double envelope = Math.min(1, seconds * 100) * Math.min(1, (0.25 - seconds) * 12);
                samples[start + i] = (short)(17000 * envelope * Math.sin(2 * Math.PI * pitch * seconds));
            }
        }
        return samples;
    }

    static long[] pulses() {
        long[] pattern = new long[PERIODS * 2];
        for (int i = 0; i < pattern.length; i += 2) {
            pattern[i] = i == 0 ? 0 : 1400;
            pattern[i + 1] = 600;
        }
        return pattern;
    }

    @SuppressWarnings("deprecation")
    private void vibrate(AudioAttributes attributes) {
        Vibrator motor = app.getSystemService(Vibrator.class);
        if (motor == null || !motor.hasVibrator()) return;
        VibrationEffect effect = VibrationEffect.createWaveform(pulses(), -1);
        if (Build.VERSION.SDK_INT >= 33)
            motor.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM));
        else motor.vibrate(effect, attributes);
        vibration = motor;
    }

    private void showStop() {
        if (!notifications.areNotificationsEnabled()) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL, "Find My Phone",
                NotificationManager.IMPORTANCE_LOW);
        channel.setSound(null, null);
        channel.enableVibration(false);
        notifications.createNotificationChannel(channel);
        Intent intent = new Intent(app, StopReceiver.class).setAction(STOP).putExtra("target", target);
        PendingIntent stop = PendingIntent.getBroadcast(app, NOTICE, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_CANCEL_CURRENT);
        Notification notice = new Notification.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.tile).setContentTitle("Find My Phone")
                .setContentText("Your paired Mac is looking for this phone. Tap to stop.")
                .setOngoing(true).setTimeoutAfter(DURATION_MS)
                .setVisibility(Notification.VISIBILITY_PUBLIC).setContentIntent(stop).setDeleteIntent(stop)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(app, R.drawable.tile),
                        "Stop", stop).build()).build();
        notifications.notify(NOTICE, notice);
    }

    public static final class StopReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent intent) {
            if (active != null && STOP.equals(intent.getAction()) &&
                    active.target.equals(intent.getStringExtra("target"))) stop(c);
        }
    }

    @Override public void run() {
        if (active != this) return;
        long left = deadline - SystemClock.elapsedRealtime();
        try {
            if (left > 0 && enabled(app) && blockedReason() == null) {
                timer.postDelayed(this, Math.min(left, 500));
                return;
            }
        } catch (RuntimeException ignored) {}
        stop(app);
    }

    static void stop(Context c) {
        PhoneFinder old = active;
        if (old == null) return;
        active = null;
        old.timer.removeCallbacks(old);
        // Release each resource independently, including after partial startup.
        try { if (old.track != null) old.track.release(); } catch (RuntimeException ignored) {}
        try { if (old.vibration != null) old.vibration.cancel(); } catch (RuntimeException ignored) {}
        try { old.notifications.cancel(NOTICE); } catch (RuntimeException ignored) {}
        try { if (old.wake != null && old.wake.isHeld()) old.wake.release(); }
        catch (RuntimeException ignored) {}
        publish(c);
    }
}
