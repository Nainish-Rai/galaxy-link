package local.galaxylink;

import java.util.*;

/** Main-thread request replay window and opaque, single-session, single-use photo handles. */
final class PhotoRequests<T> {
    static final int LIMIT = 12;
    static final long REVIEW_MS = 180_000L, ACCESS_MS = 300_000L;
    private final Map<String,Long> seen = new HashMap<>();
    private final Map<String,T> album = new HashMap<>();
    private Object connection;
    private long deadline;

    private static boolean valid(String id) {
        if (id == null || id.length() != 36) return false;
        try { return UUID.fromString(id).toString().equals(id); }
        catch (IllegalArgumentException malformed) { return false; }
    }

    boolean accept(String id, String action, String token, long at, long now, long elapsed) {
        if (!valid(id) || at < now-30000 || at > now+5000) return false;
        if ("download".equals(action)) {
            if (!valid(token)) return false;
        } else if (!("camera".equals(action) || "recent".equals(action)) || !"".equals(token)) return false;
        seen.values().removeIf(expiry -> expiry <= elapsed);
        if (seen.size() >= 128 || seen.containsKey(id)) return false;
        seen.put(id,elapsed+36000L);
        return true;
    }

    void publish(Object session, long elapsed, Map<String,T> choices) {
        clear();
        if (session == null || choices.isEmpty() || choices.size()>LIMIT) return;
        for (String key : choices.keySet()) if (!valid(key)) return;
        connection=session;
        deadline=elapsed+ACCESS_MS;
        album.putAll(choices);
    }

    void expire(Object session, long elapsed) {
        if (connection != session || elapsed >= deadline) clear();
    }

    T take(String token, Object session, long elapsed) {
        expire(session,elapsed);
        return album.remove(token);
    }

    void clear() { connection=null; deadline=0; album.clear(); }
}
