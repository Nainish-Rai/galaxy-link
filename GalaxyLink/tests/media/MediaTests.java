package local.galaxylink;

import java.util.*;

final class MediaTests {
    private static final Alerts service = new Alerts();
    private static final MediaSessionManager manager = service.manager;
    static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
    static void command(String action, String target, boolean expectSuccess) {
        String error = PhoneMedia.command(service, action, target);
        check((error == null) == expectSuccess, action + " unexpected outcome");
    }
    static String target() { return (String) Link.last.get("target"); }
    static boolean flag(String name) { return Boolean.TRUE.equals(Link.last.get(name)); }

    public static void main(String[] args) {
        PhoneMedia.start(service);
        check(flag("enabled") && !flag("active") && target().isEmpty(), "empty player list");
        MediaController radio = new MediaController(PlaybackState.STATE_PAUSED, PlaybackState.ACTION_PLAY);
        MediaController music = new MediaController(PlaybackState.STATE_PLAYING,
                PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS);
        music.info.put("title", "Song");
        music.info.put("artist", "Artist");
        manager.live = Arrays.asList(radio, music);
        manager.fire();
        check(flag("active") && flag("playing") && "Song".equals(Link.last.get("title")), "playing outranks paused");
        check(!flag("canPlay") && flag("canNext") && flag("canPause") && flag("canPrevious"), "player flags");
        String id = UUID.fromString(target()).toString();
        command("mediaNext", "", false);
        command("mediaPrevious", UUID.randomUUID().toString(), false);
        command("mediaPlay", id, false);
        command("other", id, false);
        check(music.controls.actions.isEmpty() && radio.controls.actions.isEmpty(), "invalid requests had an effect");
        command("mediaPrevious", id, true);
        command("mediaNext", id, true);
        command("mediaPause", id, true);
        check(music.controls.actions.equals(Arrays.asList("previous","next","pause")), "exact control dispatch");
        manager.live = Collections.singletonList(music);
        music.state = new PlaybackState(PlaybackState.STATE_PAUSED, PlaybackState.ACTION_PLAY);
        music.cb.onPlaybackStateChanged(music.state);
        Handler.flush();
        check(id.equals(target()) && !flag("playing") && flag("canPlay") && !flag("canPause"), "paused same player");
        command("mediaNext", id, false);
        command("mediaPlay", id, true);
        check(music.controls.actions.get(3).equals("play") && radio.cb == null, "play and detach");
        System.out.println("Playing priority, paused state, exact command support and callback updates passed");

        Bridge.off.add("preview");
        int reads = music.metadataReads;
        PhoneMedia.publish(service);
        check("".equals(Link.last.get("title")) && "".equals(Link.last.get("artist")) && music.metadataReads == reads,
                "previews off should not touch metadata");
        Bridge.off.remove("preview");
        music.info.put("artist","sensitive");
        music.info.put("title","New\nsong");
        music.cb.onMetadataChanged(music.info);
        Handler.flush();
        check("".equals(Link.last.get("artist")) && "New song".equals(Link.last.get("title")), "privacy filter");
        int sent = Link.sent;
        music.cb.onPlaybackStateChanged(music.state);
        Handler.flush();
        check(Link.sent == sent, "ignore position-only updates");
        PhoneMedia.publish(service);
        check(Link.sent == sent+1, "full refresh on reconnect");
        manager.live = Collections.singletonList(radio); // Race ahead of the session listener.
        command("mediaPlay", id, false);
        check(!target().equals(id) && radio.controls.actions.isEmpty(), "stale session command reached new player");
        String fresh = target();
        Bridge.off.add("media");
        PhoneMedia.publish(service);
        command("mediaPlay", fresh, false);
        check(!flag("enabled") && !flag("active") && radio.cb == null && manager.listener == null, "disabled state");
        Bridge.off.remove("media");
        PhoneMedia.publish(service);
        command("mediaPlay", fresh, false);
        check(!target().equals(fresh), "previous generation accepted");
        Link.up = false;
        command("mediaPlay", target(), false);
        check(radio.cb == null, "disconnect retained callback");
        Link.up = true;
        PhoneMedia.publish(service);
        manager.denied = true;
        command("mediaPlay", target(), false);
        check(!flag("enabled") && !flag("active") && radio.cb == null, "revoked session access");
        check(Bridge.retries==1, "retry a failed media provider");
        manager.denied = false;
        PhoneMedia.publish(service);
        Bridge.off.add("sync");
        command("mediaPlay", target(), false);
        PhoneMedia.publish(service);
        check(!flag("active"), "sync paused");
        Bridge.off.clear();
        PhoneMedia.publish(service);
        PhoneMedia.stop();
        check(!flag("enabled") && manager.listener == null && radio.cb == null, "listener stopped");
        check(radio.controls.actions.isEmpty(), "rejected command was dispatched");
        System.out.println("Metadata filtering, refresh, stale target rejection, disabled and revoked player checks passed");
    }
}

class Context {
    final MediaSessionManager manager = new MediaSessionManager();
    Context getApplicationContext(){ return this; }
    <T> T getSystemService(Class<T> type){ return type.cast(manager); }
}
class Alerts extends Context {}
class ComponentName { ComponentName(Context c, Class<?> clazz){} }
class JSONObject extends LinkedHashMap<String,Object> {}
class Bridge {
    static int retries;
    static void retrySnapshot(Context c,String kind){
        if(!"media".equals(kind)) throw new AssertionError();
        retries++;
    }
    static Set<String> off = new HashSet<>();
    static boolean enabled(Context c, String key){ return !off.contains(key); }
    static JSONObject message(String kind, Object... fields){
        JSONObject out = new JSONObject();
        out.put("kind", kind);
        for (int i=0;i<fields.length;i+=2) out.put((String)fields[i], fields[i+1]);
        return out;
    }
    static String digest(String value){ return value; }
    static boolean allowed(String text){ return !"sensitive".equals(text); }
}
class Link {
    static boolean up = true;
    static boolean connected(){ return up; }
    static JSONObject last;
    static int sent;
    static boolean send(JSONObject json){ sent++; last=json; return true; }
}
class Looper { static Looper getMainLooper(){ return new Looper(); } }
class Handler {
    static Runnable pending;
    Handler(Looper loop){}
    boolean hasCallbacks(Runnable r){ return pending == r; }
    void removeCallbacks(Runnable r){ if (pending == r) pending = null; }
    void postDelayed(Runnable r, long delay){ pending = r; }
    static void flush(){ Runnable r=pending; pending=null; if (r!=null) r.run(); }
}
class MediaSession { static class Token {} }
class MediaSessionManager {
    interface OnActiveSessionsChangedListener { void changed(List<MediaController> list); }
    List<MediaController> live = Collections.emptyList();
    OnActiveSessionsChangedListener listener;
    boolean denied;
    List<MediaController> getActiveSessions(ComponentName name){
        if (denied) throw new SecurityException();
        return live;
    }
    void addOnActiveSessionsChangedListener(OnActiveSessionsChangedListener l, ComponentName name, Handler h){ listener=l; }
    void removeOnActiveSessionsChangedListener(OnActiveSessionsChangedListener l){ listener=null; }
    void fire(){ listener.changed(live); Handler.flush(); }
}
class MediaMetadata extends HashMap<String,String> {
    static final String METADATA_KEY_TITLE="title", METADATA_KEY_ARTIST="artist",
            METADATA_KEY_DISPLAY_TITLE="displayTitle", METADATA_KEY_ALBUM_ARTIST="albumArtist";
    String getString(String key){ return get(key); }
}
class PlaybackState {
    static final int STATE_PLAYING=3, STATE_PAUSED=2, STATE_BUFFERING=6;
    static final long ACTION_PAUSE=2, ACTION_PLAY=4, ACTION_SKIP_TO_PREVIOUS=16, ACTION_SKIP_TO_NEXT=32;
    final int state;
    final long actions;
    PlaybackState(int state, long actions){ this.state=state; this.actions=actions; }
    int getState(){ return state; }
    long getActions(){ return actions; }
}
class MediaController {
    static class Callback {
        public void onPlaybackStateChanged(PlaybackState state){}
        public void onMetadataChanged(MediaMetadata info){}
        public void onSessionDestroyed(){}
    }
    static class TransportControls {
        final List<String> actions = new ArrayList<>();
        void play(){ actions.add("play"); }
        void pause(){ actions.add("pause"); }
        void skipToNext(){ actions.add("next"); }
        void skipToPrevious(){ actions.add("previous"); }
    }
    PlaybackState state;
    Callback cb;
    int metadataReads;
    final MediaSession.Token token = new MediaSession.Token();
    final TransportControls controls = new TransportControls();
    final MediaMetadata info = new MediaMetadata();
    MediaController(int state, long actions){ this.state=new PlaybackState(state,actions); }
    TransportControls getTransportControls(){ return controls; }
    MediaSession.Token getSessionToken(){ return token; }
    PlaybackState getPlaybackState(){ return state; }
    MediaMetadata getMetadata(){ metadataReads++; return info; }
    void registerCallback(Callback cb, Handler h){ this.cb=cb; }
    void unregisterCallback(Callback cb){ if (this.cb == cb) this.cb=null; }
}
