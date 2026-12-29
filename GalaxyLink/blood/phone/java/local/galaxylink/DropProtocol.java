package local.galaxylink;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;

/** Moves the bytes of one file each way. `drop.blood` owns the offsets, frames and checks. */
final class DropProtocol {
    static final int LIMIT = 256 * 1024 * 1024, CHUNK = 32768;
    private static final int BLE_CHUNK = 4096;
    static final long IDLE_MS = 35000;

    static final class Failure extends IOException {
        final String reason;
        Failure(String reason) { this.reason = reason; }
    }

    interface Wire {
        void send(byte[] frame) throws IOException, InterruptedException;
        byte[] next() throws IOException, InterruptedException;
    }

    // Blood has no normalization tables. An unpaired surrogate would reach it as a question mark.
    static boolean validName(String name) {
        return name != null && Normalizer.isNormalized(name, Normalizer.Form.NFC)
                && name.equals(new String(Core.utf8(name), StandardCharsets.UTF_8))
                && Core.call(CoreShare.NAME_OK, name).flag();
    }

    // Conscrypt hashes with the CPU's SHA instructions, and the bytes are already here.
    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static byte[] made(byte[] frame) throws Failure {
        if (frame.length == 0) throw new Failure("invalid");
        return frame;
    }

    /** Checks the acknowledgment that is due and returns whether others still are. */
    private static boolean acknowledged(Wire wire, String id) throws IOException, InterruptedException {
        Core.Reply r = Core.call(CoreShare.DROP_ACKED, id, wire.next());
        if (!r.flag()) throw new Failure("invalid");
        return r.flag();
    }

    static void send(Wire wire, String id, String name, int size, boolean document, boolean ble, InputStream input)
            throws IOException, InterruptedException {
        wire.send(made(Core.call(CoreShare.DROP_SEND, id, name, size, document, ble).bytes()));
        acknowledged(wire, id);
        MessageDigest hash = digest();
        byte[] buffer = new byte[ble ? BLE_CHUNK : CHUNK];
        boolean owed = false;
        for (int sent = 0; sent < size;) {
            int length = Math.min(buffer.length, size - sent);
            for (int filled = 0; filled < length;) {
                int count = input.read(buffer, filled, length - filled);
                if (count <= 0) throw new Failure("changed");
                filled += count;
            }
            hash.update(buffer, 0, length);
            Core.Reply r = Core.call(CoreShare.DROP_CHUNK, id,
                    length == buffer.length ? buffer : java.util.Arrays.copyOf(buffer, length));
            wire.send(made(r.bytes()));
            sent += length;
            owed = true;
            if (r.flag()) owed = acknowledged(wire, id);
        }
        while (owed) owed = acknowledged(wire, id);
        if (input.read() != -1) throw new Failure("changed");
        wire.send(made(Core.call(CoreShare.DROP_FINISH, id, hash.digest()).bytes()));
        acknowledged(wire, id);
    }

    // Acknowledges bytes, never publication. Only the MediaStore owner can send done=true.
    static void receive(Wire wire, String id, int size, boolean ble, OutputStream output)
            throws IOException, InterruptedException {
        MessageDigest hash = digest();
        wire.send(made(Core.call(CoreShare.DROP_READY, id, ble).bytes()));
        for (int offset = 0; offset < size;) {
            Core.Reply r = Core.call(CoreShare.DROP_DATA, id, wire.next());
            byte[] bytes = made(r.bytes());
            output.write(bytes);
            hash.update(bytes);
            offset += bytes.length;
            wire.send(made(r.bytes()));
        }
        if (!Core.call(CoreShare.DROP_VERIFY, id, wire.next(), hash.digest()).flag()) throw new Failure("invalid");
    }

    // Use a small allowlist for opening. Every other file is available through Downloads.
    static String viewType(String name, InputStream bytes) throws IOException {
        byte[] head = new byte[12];
        int count = 0;
        PushbackInputStream input = new PushbackInputStream(bytes, head.length);
        while (count < head.length) {
            int n = input.read(head, count, head.length - count);
            if (n <= 0) break;
            count += n;
        }
        String type = Core.call(CoreShare.VIEW_TYPE, name, java.util.Arrays.copyOf(head, count)).text();
        if (!"text/plain".equals(type)) return type.isEmpty() ? null : type;
        // Streams up to 8 MB, which is not worth copying into Blood.
        input.unread(head, 0, count);
        Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8.newDecoder());
        char[] buffer = new char[4096];
        try {
            for (int n; (n = reader.read(buffer)) != -1;)
                for (int i = 0; i < n; i++) if (buffer[i] == 0) return null;
        } catch (java.nio.charset.CharacterCodingException invalid) { return null; }
        return type;
    }
}
