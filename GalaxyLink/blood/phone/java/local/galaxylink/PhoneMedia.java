package local.galaxylink;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Notification-listener media access on the main thread. `media.blood` picks the player and its commands. */
final class PhoneMedia {
    private static PhoneMedia instance;
    private final Context app;
    private final ComponentName listener;
    private final MediaSessionManager manager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<MediaSession.Token, MediaController> watching = new HashMap<>();
    private boolean subscribed;
    private final Ids<MediaSession.Token> ids = new Ids<>();

    private PhoneMedia(Alerts service) {
        app = service.getApplicationContext();
        listener = new ComponentName(app, Alerts.class);
        manager = app.getSystemService(MediaSessionManager.class);
    }

    static void start(Alerts service) {
        if (instance != null) instance.detach();
        Core.call(Core.MEDIA_OFF, false);
        instance = new PhoneMedia(service);
        publish(service);
    }

    static void stop() {
        if (instance == null) return;
        instance.detach();
        instance = null;
        inactive(false);
    }

    static void publish(Context context) {
        if (instance == null) inactive(false);
        else instance.refresh(true);
    }

    private static void inactive(boolean enabled) {
        byte[] frame = Core.call(Core.MEDIA_OFF, enabled).bytes();
        Link.send(frame, "media");
    }

    // Coalesce bursts of callbacks. Do not forward playback position or artwork.
    private final Runnable update = () -> { if (instance == this) refresh(false); };
    private void changed() {
        if (instance == this && !main.hasCallbacks(update)) main.postDelayed(update, 150);
    }
    private final MediaSessionManager.OnActiveSessionsChangedListener sessions = list -> changed();
    private final MediaController.Callback callback = new MediaController.Callback() {
        public void onPlaybackStateChanged(PlaybackState state) { changed(); }
        public void onMetadataChanged(MediaMetadata metadata) { changed(); }
        public void onSessionDestroyed() { changed(); }
    };

    private void unwatch(MediaController player) {
        try { player.unregisterCallback(callback); } catch (RuntimeException ignored) {}
    }

    private void detach() {
        main.removeCallbacks(update);
        if (subscribed) {
            try { manager.removeOnActiveSessionsChangedListener(sessions); } catch (RuntimeException ignored) {}
            subscribed = false;
        }
        for (MediaController player : watching.values()) unwatch(player);
        watching.clear();
    }

    private MediaController currentPlayer() {
        if (!subscribed) {
            manager.addOnActiveSessionsChangedListener(sessions, listener, main);
            subscribed = true;
        }
        // Query Android again on every command. Callback ordering alone cannot
        // guarantee the player still exists or supports the requested operation.
        List<MediaController> live = manager.getActiveSessions(listener);
        Map<MediaSession.Token, MediaController> old = new HashMap<>(watching);
        ArrayList<Object> facts = new ArrayList<>();
        facts.add(Bridge.fresh());
        facts.add(live.size());
        ids.next();
        for (MediaController controller : live) {
            MediaSession.Token token = controller.getSessionToken();
            old.remove(token);
            if (!watching.containsKey(token)) {
                controller.registerCallback(callback, main);
                watching.put(token, controller);
            }
            PlaybackState state = controller.getPlaybackState();
            facts.add(ids.of(token));
            facts.add(state == null ? 0 : state.getState());
            facts.add(state == null ? 0 : state.getActions());
        }
        for (MediaSession.Token token : old.keySet()) unwatch(watching.remove(token));
        int chosen = (int)Core.call(Core.MEDIA_CHOOSE, facts.toArray()).number();
        return chosen > 0 && chosen <= live.size() ? live.get(chosen - 1) : null;
    }

    private static String text(MediaMetadata metadata, String first, String fallback) {
        String text = metadata.getString(first);
        if (text == null || text.isEmpty()) text = metadata.getString(fallback);
        return text == null || text.length() > 256 ? "" : text;
    }

    private MediaController refresh(boolean force) {
        if (!Link.connected() || manager == null || !Bridge.enabled(app,"sync") || !Bridge.enabled(app,"media")) {
            detach();
            inactive(false);
            return null;
        }
        MediaController player;
        try { player = currentPlayer(); }
        catch (RuntimeException unavailable) {
            detach();
            inactive(false);
            Bridge.retrySnapshot(app, "media");
            return null;
        }
        if (player == null) {
            inactive(true);
            return null;
        }
        String title = "", artist = "";
        if (Bridge.enabled(app, "preview")) {
            try {
                MediaMetadata info = player.getMetadata();
                if (info != null) {
                    title = text(info, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                    artist = text(info, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                }
            } catch (RuntimeException ignored) { /* A player may omit or invalidate metadata. */ }
        }
        byte[] frame = Core.call(Core.MEDIA_FRAME, force, title, artist).bytes();
        if (frame.length > 0 && Link.send(frame, "media")) Core.call(Core.MEDIA_SENT, frame);
        return player;
    }

    static String command(Context context, String action, String target) {
        PhoneMedia media = instance;
        if (media == null || !Bridge.enabled(context,"sync") || !Bridge.enabled(context,"media"))
            return "Media controls are off";
        MediaController player = media.refresh(false);
        if (player == null) return "No active player";
        String error = Core.call(Core.MEDIA_ACT, action, target).refusal();
        if (error != null) return error;
        try {
            MediaController.TransportControls controls = player.getTransportControls();
            switch (action) {
                case "mediaPlay": controls.play(); break;
                case "mediaPause": controls.pause(); break;
                case "mediaNext": controls.skipToNext(); break;
                case "mediaPrevious": controls.skipToPrevious(); break;
                default: return "Media action unavailable";
            }
            return null;
        } catch (RuntimeException unavailable) {
            return "Player unavailable";
        } finally { media.changed(); }
    }
}
