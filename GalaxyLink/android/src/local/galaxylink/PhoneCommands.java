package local.galaxylink;

import android.content.Context;
import android.os.SystemClock;
import java.util.HashMap;
import java.util.UUID;
import org.json.JSONObject;

/** Only reached on the main thread from the authenticated, selected connection. */
final class PhoneCommands {
    private static final HashMap<UUID,Long> recent = new HashMap<>();

    private static UUID uuid(Object raw) {
        if (!(raw instanceof String) || ((String) raw).length() != 36) return null;
        try {
            UUID id = UUID.fromString((String) raw);
            return id.toString().equalsIgnoreCase((String) raw) ? id : null;
        } catch (IllegalArgumentException badID) { return null; }
    }

    static void receive(Context c, JSONObject frame) {
        if (!Link.connected() || !Bridge.enabled(c, "sync")) return;
        UUID id = uuid(frame.opt("id"));
        if (id == null || frame.length() != 5 || !"control".equals(frame.opt("kind"))
                || !(frame.opt("action") instanceof String) || uuid(frame.opt("target")) == null
                || !(frame.opt("at") instanceof Long || frame.opt("at") instanceof Integer)) return;
        long at = frame.optLong("at"), now = System.currentTimeMillis();
        long elapsed = SystemClock.elapsedRealtime();
        recent.values().removeIf(expiry -> expiry <= elapsed);
        String error;
        if (at < now - 10000 || at > now + 5000) error = "Command expired";
        else if (recent.containsKey(id)) error = "Command already received";
        else if (recent.size() >= 128) error = "Too many commands";
        else {
            recent.put(id, elapsed + 16000);
            try {
                error = dispatch(c, frame.optString("action"), frame.optString("target"));
            } catch (RuntimeException unavailable) {
                error = "Phone control unavailable";
            }
        }
        Link.send(Bridge.message("controlResult", "id", frame.optString("id"),
                "ok", error == null, "message", error == null ? "" : error));
    }

    private static String dispatch(Context c, String action, String target) {
        switch (action) {
            case "mediaPrevious": case "mediaPlay": case "mediaPause": case "mediaNext":
                return PhoneMedia.command(c, action, target);
            case "ring": case "stopRing":
                if ("ring".equals(action) && PhoneCalls.inCall()) return "Phone is in a call";
                return PhoneFinder.command(c, action, target);
            case "answer": case "decline": case "hangup":
                return PhoneCalls.command(c, action, target);
            default: return "Unknown phone control";
        }
    }
}
