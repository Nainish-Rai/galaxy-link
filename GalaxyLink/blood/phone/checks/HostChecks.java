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

        // A destroyed state is replaced, and the link is told to start over, exactly once.
        java.lang.reflect.Field state = Core.class.getDeclaredField("state");
        state.setAccessible(true);
        int[] restarts = {0};
        Core.lost = () -> restarts[0]++;
        state.setLong(null, 0);
        check(Core.call(Core.ROUTE, 7L, 1, true).number() == 0 && restarts[0] == 1);
        check(Core.call(Core.ROUTE, 7L, 1, true).number() == 7 && restarts[0] == 1);
        Core.call(Core.ROUTES_CLEAR);
        // A refused argument is not a trap.
        check(Core.call(Core.ROUTE).number() == 0 && restarts[0] == 1);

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

        Object[] notice = {5L, 3L, "me", true, true, true, true, true, true, true, true, true, "Chat",
            "k", "com.chat", false, false, false, false, true, true, false, true, 7, 100L, 0L, true, "Ann", true, "hi", false, 0, a, b};
        check(text(Core.call(Core.NOTICE, notice).bytes()).contains("\"body\":\"Ann — hi\",\"dismissToken\":\"" + b + "\""));
        Core.call(Core.NOTICE_SENT, true);
        check(Core.call(Core.NOTICE, notice).bytes().length == 0);
        check(Core.call(Core.WITHDRAWAL).bytes().length == 0);
        Core.call(Core.NOTICE_REMOVED, "k", 100L);
        check(Core.call(Core.WITHDRAWAL).bytes().length > 0);
        Core.call(Core.WITHDRAWN);
        check(Core.call(Core.WITHDRAWAL).bytes().length == 0);
        byte[] hotspot = Core.utf8("{\"kind\":\"hotspot\",\"id\":\"" + b + "\",\"at\":" + now + "}");
        r = Core.call(Core.HOTSPOT, true, now, 5L, 3L, hotspot);
        check(r.text().equals(b) && r.text().equals("waiting") && Core.call(Core.HOTSPOT_ACTIVE, 6L, 3L).text().equals(b));
        check(!Core.call(Core.HOTSPOT_USE, 6L, 4L, b).flag() && Core.call(Core.HOTSPOT_USE, 6L, 3L, b).flag());
        check(Core.call(Core.HOTSPOT_EXPIRE, 6L, 3L).number() == 0);
        check(Core.call(Core.RADIO_STATUS, true, true, true, true, "x").text().equals("Mac nearby · Bluetooth connected"));
        check(Core.call(Core.MOBILE_STATUS, true, true, 3, "x").text().equals("Connected directly over mobile data"));
        r = Core.call(Core.INBOUND, "{\"kind\":\"dropEnd\",\"id\":\"x\"}");
        check(r.number() == 8 && r.text().equals("dropEnd"));
        check(Core.call(Core.COPY_EVENT, true, "Copy image").number() == 2);
        check(Core.call(Core.CLIP_CHOICE, true, false, false, false, false, false, false, 1000L, 900L, 0L, 1200L).number() == 5);
        check(Core.call(Core.ROUTE, 9L, 2, true).number() == 9 && Core.call(Core.ROUTE, 8L, 1, true).number() == 8);
        Core.call(Core.ROUTES_CLEAR);
        check(Core.call(Core.ROUTE, 9L, 2, false).number() == 0);
        check(Core.backoff(Core.WIFI, 0) == 1 && Core.backoff(Core.MOBILE, 100) == 120);
        check(Core.call(Core.INBOUND, "not json").number() == 0 && Core.call(Core.INBOUND, new byte[]{-1, -2}).number() == 0);
        r = Core.call(Core.INBOUND, "{\"kind\":\"ack\",\"imageProgress\":\"x\",\"offset\":4096}");
        check(r.number() == 6 && r.text().equals("x") && r.flag() && !r.flag() && r.number() == 4096);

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
        int[] ops = {1, 2, 10, 11, 12, 13, 14, 20, 21, 22, 23, 24, 30, 31, 32, 33, 34, 35, 36, 37, 38, 40, 41, 42, 43, 50, 51, 52, 53, 100, 101, 102, 103, 104, 105, 106, 107, 108, 109, 110, 111, 114, 121, 122, 130, 131, 132, 133, 999, -1};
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
        time("posted alert", 20000, () -> Core.call(Core.NOTICE, notice));
    }
    static void time(String name, int n, Runnable r) {
        for (int i = 0; i < n; i++) r.run();
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) r.run();
        System.out.printf("%s: %.1f µs%n", name, (System.nanoTime() - start) / 1000.0 / n);
    }
}
