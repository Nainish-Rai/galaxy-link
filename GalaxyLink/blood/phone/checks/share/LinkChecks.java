package local.galaxylink;

import java.net.URI;
import java.util.HashMap;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** Parse the exact address that will be shown and opened. No intent URLs, credentials or repair. */
final class OldLink {
    private static final Pattern UNSAFE = Pattern.compile("(?i)[\\p{Cc}\\p{Cf}\\p{Z}\\\\]|%(00|0a|0d|09)");
    static final long LIFETIME = 5 * 60_000L;
    final String url;
    final String origin;

    private OldLink(URI uri) {
        // Android intent filters compare schemes case-sensitively.
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        url = scheme + uri.toASCIIString().substring(uri.getScheme().length());
        origin = scheme + "://" + uri.getRawAuthority();
    }

    static OldLink parse(String raw) {
        if (raw == null || raw.length() > 4096 || UNSAFE.matcher(raw).find()) return null;
        try {
            URI uri = new URI(raw);
            if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) ||
                    uri.getHost() == null || uri.getRawUserInfo() != null ||
                    uri.getRawAuthority().contains("%") || uri.getRawAuthority().endsWith(":") ||
                    uri.getPort() == 0 || uri.getPort() > 65535) return null;
            OldLink link = new OldLink(uri);
            return link.url.length() <= 4096 ? link : null;
        } catch (Exception invalid) { return null; }
    }

    // Chrome and Samsung Internet may include a page title in EXTRA_TEXT.
    static OldLink shared(CharSequence text) {
        if (text == null || text.length() > 8192) return null;
        OldLink candidate = null;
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

}

/** Compares Blood's address rules with the 2.0 ones, kept above, on generated and hand-written input. */
class LinkChecks {
    static HandoffLink now(String raw) { return HandoffLink.read(Core.call(CoreShare.PAGE,false,HandoffLink.normal(raw))); }
    static int accepted;
    // java.net.URI lets a broken escape through when a non-ASCII character follows, or appears once text is composed.
    static final java.util.regex.Pattern BROKEN = java.util.regex.Pattern.compile("%(?![0-9a-fA-F]{2})");
    static void same(String raw) {
        if (BROKEN.matcher(HandoffLink.normal(raw)).find()) {
            if (now(raw) != null) throw new AssertionError(raw);
            return;
        }
        OldLink a = OldLink.parse(raw);
        HandoffLink b = now(raw);
        if (a == null ? b != null : b == null || !a.url.equals(b.url) || !a.origin.equals(b.origin))
            throw new AssertionError(raw + " -> " + (a == null ? null : a.url) + " / " + (b == null ? null : b.url));
        if (a != null) accepted++;
        OldLink c = OldLink.shared("Title " + raw + " end");
        HandoffLink d = HandoffLink.shared("Title " + raw + " end");
        if (c == null ? d != null : d == null || !c.url.equals(d.url)) throw new AssertionError("shared: " + raw);
    }
    public static void main(String[] args) {
        // Text is refused or kept, never repaired into another address.
        for (String bad : new String[]{"https://\u212Aexample.com/x", "https://a.com/\uD800x", "See https://\u212Aexample.com/x",
                "{\"url\":\"https:\\/\\/\u212Aexample.com\"}"})
            if (!HandoffLink.normal(bad).isEmpty()) throw new AssertionError(bad);
        for (String good : new String[]{"https://a.com/caf\u00e9", "Title \uD83C\uDF0E https://a.com/#https://\u00e9"})
            if (!HandoffLink.normal(good).equals(good)) throw new AssertionError(good);

        String[] parts = {"http://","https://","HTTPS://","ftp://","https:/","a","example.org","EXAMPLE.org","sub.a-b.co","a_b","-a","a-","1.2.3.4","1.2.3","1.2.3.400",
                "01.2.3.4","a.1","a.1b","a..b","a.","[::1]","[1::2::3]","[fe80::1%25en0]","[::ffff:1.2.3.4]",":80",":",":0",":65535",":65536",":0443",":8a","@","u@","u:p@","/","//","/read","?q=a","&b=[1]","?","#","#x",
                "%20","%2","%zz","%00","%0a","%7F","%e2%80%ae","é","e\u0301","🍋","日本","\u202e","\u200b","\u00a0","\u3000","\u2028"," ","\t","\n","\\","\"","<",">","{","|","^","`","'","(",")","*","!","~",";",",","+","$","=","[","]","."};
        java.util.Random random = new java.util.Random(7);
        for (int i = 0; i < 400000; i++) {
            StringBuilder s = new StringBuilder(random.nextInt(8) == 0 ? "" : parts[random.nextInt(3)]);
            if (random.nextInt(4) != 0) s.append(parts[5 + random.nextInt(19)]);
            for (int n = random.nextInt(6); n > 0; n--) s.append(parts[random.nextInt(parts.length)]);
            same(s.toString());
        }
        if (accepted < 20000) throw new AssertionError("Too few accepted: " + accepted);
        same("https://a/" + new String(new char[4086]).replace('\0','z'));
        same("https://a/" + new String(new char[4087]).replace('\0','z'));
        System.out.println("400000 generated addresses matched the 2.0 rules, " + accepted + " of them accepted");
    }
}
