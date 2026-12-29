package local.galaxylink;

import java.nio.*;
import java.nio.charset.StandardCharsets;

/**
 * The Blood library. `ops.blood` lists the same operation numbers. A trap answers null, which
 * reads as zeros and empty text, and every operation uses those to mean "no".
 */
final class Core {
    static final int ROUTE = 1, COMMAND = 2, ROUTES_CLEAR = 3;
    static final int CALLS = 10, CALLS_OFF = 11, CALL_TRACKED = 12, CALL_REMOVED = 13, CALL_ACT = 14;
    static final int MEDIA_CHOOSE = 20, MEDIA_FRAME = 21, MEDIA_SENT = 22, MEDIA_OFF = 23, MEDIA_ACT = 24;
    static final int NOTICE = 30, NOTICE_SENT = 31, NOTICE_REMOVED = 32, NOTICE_RESET = 33, WITHDRAWAL = 34, WITHDRAWN = 35;
    static final int ALERTS_CHANGED = 36, RENEW = 37, RENEWED = 38, REPLY = 40, REPLY_TARGET = 41, DISMISS = 42, DISMISS_TARGET = 43;
    static final int HOTSPOT = 50, HOTSPOT_ACTIVE = 51, HOTSPOT_EXPIRE = 52, HOTSPOT_USE = 53;
    static final int DELIVERY = 60, DELIVERY_REMOVED = 61, DELIVERIES = 62, DELIVERIES_CLEAR = 63, CODE = 64, TOGGLE = 65;
    static final int INBOUND = 100, STATUS = 101, CLIP = 102, IMAGE_START = 103, CHUNK_SIZE = 104, RESULT = 105, TEST_NOTICE = 106;
    static final int REPLY_RESULT = 107, DISMISS_RESULT = 108, HOTSPOT_RESULT = 109;
    static final int FIND = 110, RING_ALLOWED = 111, CHIME = 112, PULSES = 113, FINDER = 114;
    static final int COPY_EVENT = 121, CLIP_CHOICE = 122;
    static final int PRESENCE = 125, PRESENCE_ANSWER = 126, LOCK = 127, LOCK_ANSWER = 128, IS_SHOP = 129;
    static final int TOGGLES = 134, TOGGLE_RESULT = 135, IS_RIDE = 136;
    static final int PAIR_SCAN = 140, PAIR_CLAIM = 141, PAIR_CODE = 142, PAIR_ANSWER = 143;
    static final int BACKOFF = 130, LINK_STATUS = 131, RADIO_STATUS = 132, MOBILE_STATUS = 133;
    static final int WIFI = 1, BLUETOOTH = 2, MOBILE = 3;

    /** The first of `CoreShare`'s operations. They keep state too. */
    static final int SHARE = 200;

    private static final byte[] NONE = {};
    /** Restarts everything that shares the state, after a trap destroyed it. Set by {@link Link}. */
    static volatile Runnable lost;
    private static long state;
    static { System.loadLibrary("galaxy"); state = open(); }

    private static native long open();
    private static native boolean usable(long state);
    private static native byte[] run(long state, int op, byte[] input);
    private static native byte[] ask(int op, byte[] input);
    private static native boolean allowed(byte[] text);
    private static native byte[] chunk(byte[] id, boolean diagnostic, boolean bluetooth, byte[] image, int at);

    static Reply call(int op, Object... args) {
        byte[] input = pack(args), out;
        if (op >= 100 && op < SHARE) out = ask(op, input);
        else {
            boolean trapped;
            synchronized (Core.class) {
                out = run(state, op, input);
                trapped = out == null && !usable(state);
                if (trapped) state = open();
            }
            Runnable restart = lost;
            if (trapped && restart != null) restart.run();
        }
        return new Reply(out);
    }
    static boolean allowed(String text) { return text != null && text.length() <= 16384 && allowed(utf8(text)); }
    static byte[] chunk(String id, boolean diagnostic, boolean bluetooth, byte[] image, int at) {
        byte[] out = chunk(utf8(id), diagnostic, bluetooth, image, at);
        return out == null ? NONE : out;
    }
    static int backoff(int which, int previous) { return (int)Math.max(1, call(BACKOFF, which, previous).number()); }
    static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    /** Booleans and numbers take 8 bytes. Text and bytes take a 4-byte length, then the data. */
    static byte[] pack(Object... args) {
        int size = 0;
        Object[] parts = args.clone();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] == null) parts[i] = NONE;
            else if (parts[i] instanceof String) parts[i] = utf8((String)parts[i]);
            size += parts[i] instanceof byte[] ? 4 + ((byte[])parts[i]).length : 8;
        }
        ByteBuffer out = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        for (Object part : parts) {
            if (part instanceof byte[]) out.putInt(((byte[])part).length).put((byte[])part);
            else if (part instanceof Boolean) out.putLong((Boolean)part ? 1 : 0);
            else out.putLong(((Number)part).longValue());
        }
        return out.array();
    }

    static final class Reply {
        final byte[] raw;
        private final ByteBuffer in;
        Reply(byte[] data) {
            raw = data == null ? NONE : data;
            in = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        }
        long number() { return in.remaining() < 8 ? 0 : in.getLong(); }
        boolean flag() { return number() == 1; }
        byte[] bytes() {
            if (in.remaining() < 4) return NONE;
            int length = in.getInt();
            if (length < 0 || length > in.remaining()) return NONE;
            byte[] out = new byte[length];
            in.get(out);
            return out;
        }
        String text() { return new String(bytes(), StandardCharsets.UTF_8); }
        /** Null for yes. Otherwise the reason to show. */
        String refusal() {
            if (flag()) return null;
            String reason = text();
            return reason.isEmpty() ? "Phone control unavailable" : reason;
        }
    }
}
