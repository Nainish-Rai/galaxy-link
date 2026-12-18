package local.galaxylink;

import java.net.URI;
import java.util.HashMap;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** Parse the exact address that will be shown and opened. No intent URLs, credentials or repair. */
final class HandoffLink {
    private static final Pattern UNSAFE = Pattern.compile("(?i)[\\p{Cc}\\p{Cf}\\p{Z}\\\\]|%(00|0a|0d|09)");
    static final long LIFETIME = 5 * 60_000L;
    final String url;
    final String origin;

    private HandoffLink(URI uri) {
        // Android intent filters compare schemes case-sensitively.
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        url = scheme + uri.toASCIIString().substring(uri.getScheme().length());
        origin = scheme + "://" + uri.getRawAuthority();
    }

    static HandoffLink parse(String raw) {
        if (raw == null || raw.length() > 4096 || UNSAFE.matcher(raw).find()) return null;
        try {
            URI uri = new URI(raw);
            if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) ||
                    uri.getHost() == null || uri.getRawUserInfo() != null ||
                    uri.getRawAuthority().contains("%") || uri.getRawAuthority().endsWith(":") ||
                    uri.getPort() == 0 || uri.getPort() > 65535) return null;
            HandoffLink link = new HandoffLink(uri);
            return link.url.length() <= 4096 ? link : null;
        } catch (Exception invalid) { return null; }
    }

    // Chrome and Samsung Internet may include a page title in EXTRA_TEXT.
    static HandoffLink shared(CharSequence text) {
        if (text == null || text.length() > 8192) return null;
        HandoffLink candidate = null;
        for (String part : text.toString().split("\\s+")) {
            if (!part.regionMatches(true, 0, "http://", 0, 7) &&
                    !part.regionMatches(true, 0, "https://", 0, 8)) continue;
            if (candidate != null) return null;
            candidate = parse(part);
            if (candidate == null) return null;
        }
        return candidate;
    }

    static boolean validID(String id) {
        if (id == null || id.length() != 36) return false;
        try { return UUID.fromString(id).toString().equals(id); }
        catch (IllegalArgumentException bad) { return false; }
    }

    /** One in-memory review slot. Never replace a page while the user is checking it. */
    static final class Inbox {
        private final HashMap<String,Long> recent = new HashMap<>();
        private String id;
        private HandoffLink page;
        private long expires;

        boolean accept(String id, String url, long at, long now, long elapsed) {
            HandoffLink link = parse(url);
            if (!validID(id) || link == null || at < now - 30000 || at > now + 5000) return false;
            recent.values().removeIf(until -> until <= elapsed);
            if (recent.containsKey(id) || recent.size() >= 128) return false;
            recent.put(id, elapsed + 36000);
            if (pending(elapsed) != null) return false;
            this.id = id;
            page = link;
            expires = elapsed + LIFETIME;
            return true;
        }

        String pending(long elapsed) {
            if (elapsed >= expires) clear();
            return id;
        }
        HandoffLink current(String token, long elapsed) {
            return token != null && token.equals(pending(elapsed)) ? page : null;
        }
        void clear() { id = null; page = null; }
    }
}
