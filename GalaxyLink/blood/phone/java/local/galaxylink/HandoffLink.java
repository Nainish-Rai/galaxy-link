package local.galaxylink;

import java.text.Normalizer;
import java.util.regex.*;

/** An address `handoff.blood` accepted, exactly as it will be shown and opened. */
final class HandoffLink {
    static final long LIFETIME = 5 * 60_000L;
    final String url;
    final String origin;

    private HandoffLink(String url, String origin) { this.url = url; this.origin = origin; }

    static HandoffLink read(Core.Reply r) {
        String url = r.text(), origin = r.text();
        return url.isEmpty() || origin.isEmpty() ? null : new HandoffLink(url, origin);
    }
    private static final Pattern AUTHORITY = Pattern.compile("(?i)(?<![^\\s\"(<])https?:(?:\\\\?/){2}([^/\\\\?#\\s\"]*)");

    /**
     * Blood percent-encodes the text it gets and has no normalization tables. Normalizing can turn
     * a refused character into an allowed one, so a doubtful original answers nothing.
     */
    static String normal(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) i++;
            else if (Character.isSurrogate(c)) return "";
        }
        Matcher m = AUTHORITY.matcher(text);
        while (m.find()) if (!m.group(1).chars().allMatch(c -> c < 0x80)) return "";
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }

    // Chrome and Samsung Internet may include a page title in EXTRA_TEXT.
    static HandoffLink shared(CharSequence text) {
        if (text == null || text.length() > 8192) return null;
        return read(Core.call(CoreShare.PAGE, true, normal(text.toString())));
    }
}
