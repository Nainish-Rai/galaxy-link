package local.galaxylink;

import java.util.*;

/** Runs the real `Core.java` against the Blood library on the Mac's JVM. No Android runtime. */
final class HostChecks {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static String text(byte[] b) { return new String(b, java.nio.charset.StandardCharsets.UTF_8); }

    public static void main(String[] args) throws Exception {
        String a = "11111111-2222-4333-8444-555555555555", b = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee";
        check(Core.allowed("hello 🌎") && !Core.allowed("password: x") && !Core.allowed("") && !Core.allowed(null));
        check(!Core.allowed("★".repeat(6000)) && Core.allowed("a b ".repeat(4096)) && !Core.allowed("a b ".repeat(4097)));

        long now = 1800000000000L;
        byte[] line = Core.utf8("{\"kind\":\"control\",\"id\":\"" + b + "\",\"action\":\"ring\",\"target\":\"" + a + "\",\"at\":" + now + "}");
        Core.Reply r = Core.call(Core.COMMAND, now, 5L, line);
        check(r.number() == 4 && r.text().equals(b) && r.text().equals("ring") && r.text().equals(a));
        r = Core.call(Core.COMMAND, now, 5L, line);
        check(r.number() == 1 && text(r.bytes()).contains("Command already received"));
        check(text(Core.call(Core.RESULT, b, null, true).bytes()).contains("\"ok\":true,\"message\":\"\""));
        check(text(Core.call(Core.RESULT, b, "", false).bytes()).contains("Phone control unavailable"));

        check(Core.call(Core.FIND, "ring", a, true, false, "", "").refusal() == null);
        check(Core.call(Core.FIND, "ring", a, true, true, "", "").refusal().equals("Phone is in a call"));
        check(Core.call(Core.RING_ALLOWED, 0, 2).refusal().equals("Do Not Disturb is on"));
        check(Core.call(Core.CHIME).bytes().length == 22050 * 4);
        r = Core.call(Core.PULSES);
        check(r.number() == 0 && r.number() == 600 && r.number() == 1400);

        Object[] call = {true, a, 1, "key", 1L, false, 1, true, true, false, 1, 7L, "Answer", true, false, false, true};
        check(text(Core.call(Core.CALLS, call).bytes()).contains("\"canAnswer\":true"));
        check(Core.call(Core.CALL_TRACKED, "key").flag());
        r = Core.call(Core.CALL_ACT, "answer", b);
        check(r.number() == 0 && r.text().equals("Call changed or ended"));
        r = Core.call(Core.CALL_ACT, "answer", a);
        check(r.number() == 7 && text(r.bytes()).contains("\"canAnswer\":false"));

        check(Core.call(Core.MEDIA_CHOOSE, a, 2, 1L, 2, 4L, 2L, 3, 2L).number() == 2);
        byte[] media = Core.call(Core.MEDIA_FRAME, false, "Song", "Artist").bytes();
        check(text(media).contains("\"canPause\":true"));
        Core.call(Core.MEDIA_SENT, media);
        check(Core.call(Core.MEDIA_FRAME, false, "Song", "Artist").bytes().length == 0);
        check(Core.call(Core.MEDIA_ACT, "mediaPause", a).refusal() == null);
        check(Core.call(Core.MEDIA_ACT, "mediaPlay", a).refusal() != null);

        check(Core.call(Core.ALERT_ALLOWED, "com.chat", "me", false, false, false, false).flag());
        check(Core.call(Core.NOTICE, "k", "Chat", "Ann", "hi", true).bytes().length > 0);
        Core.call(Core.NOTICE_QUEUED);
        check(Core.call(Core.NOTICE, "k", "Chat", "Ann", "hi", true).bytes().length == 0);
        check(Core.call(Core.NOTICE_REMOVED, "k").bytes().length > 0);
        check(Core.call(Core.COPY_EVENT, true, "Copy image").number() == 2);
        check(Core.call(Core.CLIP_CHOICE, true, false, false, false, false, false, false, 1000L, 900L, 0L, 1200L).number() == 5);
        check(Core.call(Core.ROUTE, 9L, 2, true).number() == 9 && Core.call(Core.ROUTE, 8L, 1, true).number() == 8);
        Core.call(Core.ROUTES_CLEAR);
        check(Core.call(Core.ROUTE, 9L, 2, false).number() == 0);
        check(Core.backoff(Core.WIFI, 0) == 1 && Core.backoff(Core.MOBILE, 100) == 120);
        check(Core.call(Core.INBOUND, "not json").number() == 0 && Core.call(Core.INBOUND, new byte[]{-1, -2}).number() == 0);
        r = Core.call(Core.INBOUND, "{\"kind\":\"ack\",\"imageProgress\":\"x\",\"offset\":4096}");
        check(r.number() == 6 && r.text().equals("x") && r.flag() && !r.flag() && r.number() == 4096);

        ArrayList<Object> facts = new ArrayList<>(List.of(34));
        for (int i = 0; i < 10; i++) facts.add(true);
        facts.addAll(List.of(true, 1, false, true, "state", "radio", "mobile", false, true, true, false, 1, "Done", 3, 4));
        r = Core.call(Core.SCREEN, facts.toArray());
        long rows = r.number();
        String all = "";
        for (int i = 0; i < rows; i++) {
            r.number(); r.text(); all += r.text() + "\n";
            for (int skip = 0; skip < 7; skip++) r.number();
        }
        check(rows == 33 && all.contains("Connected over Wi-Fi\nradio\n") && all.endsWith("Done\nText received  3   ·   Delivered to Mac  4\n"));
        System.out.println("Java and Blood agree on every operation");

        byte[] image = new byte[100000];
        new Random(1).nextBytes(image);
        for (boolean ble : new boolean[]{false, true}) {
            int size = (int)Core.call(Core.CHUNK_SIZE, ble).number();
            for (int at = 0; at < image.length; at += size) {
                byte[] part = Arrays.copyOfRange(image, at, Math.min(image.length, at + size));
                check(text(Core.chunk(a, false, ble, image, at)).equals("{\"kind\":\"image\",\"id\":\"" + a + "\",\"offset\":" + at
                        + ",\"size\":100000,\"data\":\"" + Base64.getEncoder().encodeToString(part) + "\"}\n"));
            }
        }
        check(Core.chunk(a, false, false, image, -1).length == 0 && Core.chunk(a, false, false, image, 100000).length == 0);
        System.out.println("Image chunks match the Java encoding, and offsets outside the image are refused");

        // Truncated and random input must answer nothing, and must not poison later calls.
        Random random = new Random(7);
        int[] ops = {1, 2, 10, 11, 12, 13, 14, 20, 21, 22, 23, 24, 30, 32, 100, 101, 102, 103, 104, 105, 106, 110, 111, 114, 120, 121, 122, 130, 131, 140, 999, -1};
        for (int i = 0; i < 200000; i++) {
            Object[] junk = new Object[random.nextInt(6)];
            for (int n = 0; n < junk.length; n++) {
                byte[] bytes = new byte[random.nextInt(40)];
                random.nextBytes(bytes);
                junk[n] = random.nextBoolean() ? (Object)random.nextLong() : bytes;
            }
            Core.call(ops[random.nextInt(ops.length)], junk);
        }
        check(Core.call(Core.COPY_EVENT, true, "Copy").number() == 1);
        Core.call(Core.ROUTES_CLEAR);
        check(Core.call(Core.ROUTE, 3L, 1, true).number() == 3);
        System.out.println("200000 malformed calls were refused and the library still answers");

        check(Core.call(Core.INBOUND, "[".repeat(131000)).number() == 0);
        check(Core.call(Core.INBOUND, "{\"a\":".repeat(20000)).number() == 0);
        check(Core.call(Core.INBOUND, "x".repeat(131073)).number() == 0);
        System.out.println("Deeply nested and oversized lines were refused");

        time("filter, 1 KB", 20000, () -> Core.allowed("plain words and more ".repeat(48)));
        time("image chunk, 32 KB", 5000, () -> Core.chunk(a, false, false, image, 0));
        time("settings screen", 20000, () -> Core.call(Core.SCREEN, facts.toArray()));
    }
    static void time(String name, int n, Runnable r) {
        for (int i = 0; i < n; i++) r.run();
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) r.run();
        System.out.printf("%s: %.1f µs%n", name, (System.nanoTime() - start) / 1000.0 / n);
    }
}
