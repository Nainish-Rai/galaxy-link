package local.galaxylink;

import java.text.Normalizer;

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
    // Blood percent-encodes the text it gets and has no normalization tables.
    static String normal(String text) { return Normalizer.normalize(text, Normalizer.Form.NFC); }

    // Chrome and Samsung Internet may include a page title in EXTRA_TEXT.
    static HandoffLink shared(CharSequence text) {
        if (text == null || text.length() > 8192) return null;
        return read(Core.call(CoreShare.PAGE, true, normal(text.toString())));
    }
}
