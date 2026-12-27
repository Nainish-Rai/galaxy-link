package local.galaxylink;

import java.util.HashMap;
import java.util.UUID;

/** One short-lived, non-replayable request. Only a local tap can consume it. */
final class HotspotRequest {
    static final long LIFETIME = 90000;
    private final HashMap<String, Long> seen = new HashMap<>();
    private String current;
    private long expires;
    private Object session;

    String accept(String id, long at, long now, long elapsed, Object route) {
        if (route == null || id == null || id.length() != 36 || at < now - 20000 || at > now + 5000)
            return "expired";
        try {
            if (!UUID.fromString(id).toString().equals(id)) return "expired";
        } catch (IllegalArgumentException invalid) { return "expired"; }
        seen.values().removeIf(end -> end <= elapsed);
        if (seen.containsKey(id)) return "expired";
        if (seen.size() >= 32) return "busy";
        seen.put(id,elapsed + 30000);
        if (active(elapsed,route) != null) return "busy";
        current = id;
        expires = elapsed + LIFETIME;
        session = route;
        return "waiting";
    }
    String active(long elapsed, Object route) {
        return session == route && elapsed < expires ? current : null;
    }
    boolean clearIfInvalid(long elapsed, Object route) {
        if (current == null || active(elapsed,route) != null) return false;
        current = null;
        session = null;
        return true;
    }
    boolean consume(String id, long elapsed, Object route) {
        if (id == null || !id.equals(active(elapsed,route))) return false;
        current = null;
        session = null;
        return true;
    }
}
