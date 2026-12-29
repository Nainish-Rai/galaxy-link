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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.json.JSONObject;

/** Notification-listener media access. All state and callbacks live on the main thread. */
final class PhoneMedia {
    private static PhoneMedia instance;
    private final Context app;
    private final ComponentName listener;
    private final MediaSessionManager manager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<MediaSession.Token, MediaController> watching = new HashMap<>();
    private boolean subscribed;
    private MediaSession.Token selected;
    private String target = "", lastDigest = "";

    private PhoneMedia(Alerts service) {
        app = service.getApplicationContext();
        listener = new ComponentName(app, Alerts.class);
        manager = app.getSystemService(MediaSessionManager.class);
    }

    static void start(Alerts service) {
        if (instance != null) instance.detach();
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
        if (Link.connected()) Link.send(Bridge.message("media", "enabled",enabled,
                "active",false, "target","", "playing",false, "title","", "artist","",
                "canPlay",false, "canPause",false, "canNext",false, "canPrevious",false));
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
        selected = null;
        target = lastDigest = "";
    }

    private static final class Player {
        final MediaController controller;
        final boolean playing, canPlay, canPause, canNext, canPrevious;

        Player(MediaController controller, PlaybackState state) {
            this.controller = controller;
            playing = state.getState() != PlaybackState.STATE_PAUSED;
            long actions = state.getActions();
            // Only explicit commands. A toggle can do the opposite if the phone changes state.
            canPlay = !playing && (actions & PlaybackState.ACTION_PLAY) != 0;
            canPause = playing && (actions & PlaybackState.ACTION_PAUSE) != 0;
            canNext = (actions & PlaybackState.ACTION_SKIP_TO_NEXT) != 0;
            canPrevious = (actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0;
        }
    }

    private Player currentPlayer() {
        if (!subscribed) {
            manager.addOnActiveSessionsChangedListener(sessions, listener, main);
            subscribed = true;
        }
        // Query Android again on every command. Callback ordering alone cannot
        // guarantee the player still exists or supports the requested operation.
        List<MediaController> live = manager.getActiveSessions(listener);
        Map<MediaSession.Token, MediaController> old = new HashMap<>(watching);
        Player best = null;
        int priority = 0;
        for (MediaController controller : live) {
            MediaSession.Token token = controller.getSessionToken();
            old.remove(token);
            if (!watching.containsKey(token)) {
                controller.registerCallback(callback, main);
                watching.put(token, controller);
            }
            PlaybackState state = controller.getPlaybackState();
            if (state == null) continue;
            int rank;
            switch (state.getState()) {
                case PlaybackState.STATE_PLAYING: rank = 3; break;
                case PlaybackState.STATE_BUFFERING: rank = 2; break;
                case PlaybackState.STATE_PAUSED: rank = 1; break;
                default: continue;
            }
            if (rank > priority) {
                best = new Player(controller, state);
                priority = rank;
            }
        }
        for (MediaSession.Token token : old.keySet()) unwatch(watching.remove(token));
        return best;
    }

    private static String display(MediaMetadata metadata, String first, String fallback) {
        String text = metadata.getString(first);
        if (text == null || text.isEmpty()) text = metadata.getString(fallback);
        if (text == null || text.length() > 256) return "";
        text = text.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ").trim();
        return Bridge.allowed(text) ? text : "";
    }

    private Player refresh(boolean force) {
        if (!Link.connected() || manager == null || !Bridge.enabled(app,"sync") || !Bridge.enabled(app,"media")) {
            detach();
            inactive(false);
            return null;
        }
        Player player;
        try { player = currentPlayer(); }
        catch (RuntimeException unavailable) {
            detach();
            inactive(false);
            Bridge.retrySnapshot(app, "media");
            return null;
        }
        if (player == null) {
            selected = null;
            target = lastDigest = "";
            inactive(true);
            return null;
        }
        MediaSession.Token token = player.controller.getSessionToken();
        if (!token.equals(selected)) {
            selected = token;
            target = UUID.randomUUID().toString();
        }
        String title = "", artist = "";
        if (Bridge.enabled(app, "preview")) {
            try {
                MediaMetadata info = player.controller.getMetadata();
                if (info != null) {
                    title = display(info, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                    artist = display(info, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                }
            } catch (RuntimeException ignored) { /* A player may omit or invalidate metadata. */ }
        }
        JSONObject message = Bridge.message("media", "enabled",true, "active",true, "target",target,
                "playing",player.playing, "title",title, "artist",artist, "canPlay",player.canPlay,
                "canPause",player.canPause, "canNext",player.canNext, "canPrevious",player.canPrevious);
        String digest = Bridge.digest(message.toString());
        if ((force || !digest.equals(lastDigest)) && Link.send(message)) lastDigest = digest;
        return player;
    }

    static String command(Context context, String action, String target) {
        PhoneMedia media = instance;
        if (media == null || !Bridge.enabled(context,"sync") || !Bridge.enabled(context,"media"))
            return "Media controls are off";
        Player player = media.refresh(false);
        if (player == null) return "No active player";
        if (target == null || target.isEmpty() || !target.equals(media.target)) return "Media player changed";
        try {
            MediaController.TransportControls controls = player.controller.getTransportControls();
            if ("mediaPlay".equals(action) && player.canPlay) controls.play();
            else if ("mediaPause".equals(action) && player.canPause) controls.pause();
            else if ("mediaNext".equals(action) && player.canNext) controls.skipToNext();
            else if ("mediaPrevious".equals(action) && player.canPrevious) controls.skipToPrevious();
            else return "Media action unavailable";
            media.changed();
            return null;
        } catch (RuntimeException unavailable) {
            media.changed();
            return "Player unavailable";
        }
    }
}
