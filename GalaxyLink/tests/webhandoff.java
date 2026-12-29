package local.galaxylink;
import java.util.UUID;

class WebHandoffTests {
    static void check(boolean b) { if (!b) throw new AssertionError(); }
    static String id() { return UUID.randomUUID().toString(); }
    public static void main(String[] args) {
        String url = "https://example.org:8443/read?q=a%20b&c=two#part";
        check(HandoffLink.parse(url).origin.equals("https://example.org:8443"));
        check(HandoffLink.shared("News article\n" + url).url.equals(url));
        check(HandoffLink.shared("A topic " + url + " more words").url.equals(url));
        check(HandoffLink.shared(url + " " + url) == null);
        check(HandoffLink.shared("Title only") == null);
        check(HandoffLink.parse("https://example.org/🍋").url.endsWith("%F0%9F%8D%8B"));
        check(HandoffLink.parse("http://[::1]/") != null);
        check(HandoffLink.parse("HTTPS://example.org/ABC").url.equals("https://example.org/ABC"));
        for (String invalid : new String[]{null,"","file:///tmp/a","javascript:alert(1)","intent://a","content://a",
                "https:foo","https://","https://user@example.org/","https://user:pass@example.org",
                "http://a:65536","https://a:","https://a:0","https://a%2fb/","https://a\\@b/",
                "https://a/\u202Ehidden","https://a/\nfoo","https://a/%0D","https://a/%00","https://a/%xx",
                "https://a/path x","https://a/"+new String(new char[4096]).replace('\0','z')})
            if (HandoffLink.parse(invalid) != null) throw new AssertionError(invalid);
        HandoffLink.Inbox box = new HandoffLink.Inbox();
        String first = id(), next = id();
        long now = 2000000, elapsed = 321;
        check(!box.accept("1-2-3-4-5",url,now,now,elapsed));
        check(!box.accept(id(),url,now-30001,now,elapsed));
        check(!box.accept(id(),url,now+5001,now,elapsed));
        check(!box.accept(id(),"data:text/html,1",now,now,elapsed));
        check(box.accept(first,url,now,now,elapsed));
        check(!box.accept(next,url,now,now,elapsed));
        check(box.current(next,elapsed) == null && box.current(first,elapsed).url.equals(url));
        box.clear();
        check(box.pending(elapsed) == null);
        check(!box.accept(first,url,now,now,elapsed));
        check(!box.accept(next,url,now,now,elapsed));
        check(box.accept(id(),url,now,now,elapsed));
        check(box.pending(elapsed + 299999) != null);
        check(box.pending(elapsed + 300000) == null);
        System.out.println("Android Handoff SDK build, titled shares, URL safety, pending page, expiry and replay passed");
    }
}
