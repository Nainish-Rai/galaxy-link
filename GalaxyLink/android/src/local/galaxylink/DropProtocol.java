package local.galaxylink;

import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.*;

/** Bounded, ordered file protocol. Exactly one writer per transfer, even over BLE. */
final class DropProtocol {
    static final int LIMIT = 256 * 1024 * 1024, CHUNK = 32768, BLE_CHUNK = 4096;
    static final long IDLE_MS = 35000;

    static final class Failure extends IOException {
        final String reason;
        Failure(String reason) { this.reason = reason; }
    }

    interface Wire {
        void send(JSONObject frame) throws IOException, InterruptedException;
        JSONObject next() throws IOException, InterruptedException;
        void progress(int offset);
    }

    static boolean validID(String id) {
        if (id == null || id.length() != 36) return false;
        try { return UUID.fromString(id).toString().equals(id); }
        catch (IllegalArgumentException invalid) { return false; }
    }

    static boolean validName(String name) {
        if (name == null || name.isEmpty() || name.length() > 200 ||
                name.getBytes(StandardCharsets.UTF_8).length > 200 ||
                name.startsWith(".") || name.endsWith(".") ||
                Character.isSpaceChar(name.codePointAt(0)) || Character.isSpaceChar(name.codePointBefore(name.length())) ||
                !Normalizer.isNormalized(name, Normalizer.Form.NFC)) return false;
        for (int i = 0; i < name.length();) {
            int cp = name.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '/' || cp == '\\' || cp == ':') return false;
            switch (Character.getType(cp)) {
                case Character.CONTROL: case Character.FORMAT: case Character.LINE_SEPARATOR:
                case Character.PARAGRAPH_SEPARATOR: case Character.SURROGATE: return false;
            }
        }
        return true;
    }

    private static long number(Object value) {
        return value instanceof Integer || value instanceof Long ? ((Number)value).longValue() : -1;
    }

    static int startSize(JSONObject frame) throws Failure {
        long size = number(frame.opt("size"));
        if (frame.length() != 5 || !"dropStart".equals(frame.opt("kind")) ||
                !validID(frame.optString("id")) || !(frame.opt("name") instanceof String) ||
                !validName(frame.optString("name")) || !(frame.opt("document") instanceof Boolean) || size < 0)
            throw new Failure("invalid");
        if (size > LIMIT) throw new Failure("tooLarge");
        return (int)size;
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder();
        for (byte b : bytes) text.append(Character.forDigit((b >>> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return text.toString();
    }

    private static void expect(Wire wire, String id, int offset, boolean done) throws IOException, InterruptedException {
        JSONObject m = wire.next();
        if (m.length() != 4 || !"dropAck".equals(m.opt("kind")) || !id.equals(m.opt("id")) ||
                number(m.opt("offset")) != offset || !Boolean.valueOf(done).equals(m.opt("done")))
            throw new Failure("invalid");
        wire.progress(offset);
    }

    static void send(Wire wire, String id, String name, int size, boolean document, boolean ble, InputStream input)
            throws IOException, InterruptedException {
        JSONObject start = Bridge.message("dropStart", "id",id,"name",name,"size",size,"document",document);
        startSize(start);
        wire.send(start);
        expect(wire, id, 0, false);
        MessageDigest hash = digest();
        int sent = 0;
        byte[] buffer = new byte[ble ? BLE_CHUNK : CHUNK];
        ArrayDeque<Integer> pending = new ArrayDeque<>();
        while (sent < size) {
            int length = Math.min(buffer.length, size - sent);
            int filled = 0;
            while (filled < length) {
                int count = input.read(buffer, filled, length - filled);
                if (count <= 0) throw new Failure("changed");
                filled += count;
            }
            hash.update(buffer, 0, length);
            String data = Base64.getEncoder().encodeToString(length == buffer.length ? buffer : Arrays.copyOf(buffer, length));
            wire.send(Bridge.message("dropChunk", "id",id,"offset",sent,"data",data));
            sent += length;
            pending.addLast(sent);
            if (pending.size() == (ble ? 1 : 4)) expect(wire, id, pending.removeFirst(), false);
        }
        while (!pending.isEmpty()) expect(wire, id, pending.removeFirst(), false);
        if (input.read() != -1) throw new Failure("changed");
        wire.send(Bridge.message("dropEnd", "id",id,"sha256",hex(hash.digest())));
        expect(wire, id, size, true);
    }

    static JSONObject ack(String id, int offset, boolean done) {
        return Bridge.message("dropAck","id",id,"offset",offset,"done",done);
    }

    // Acknowledges bytes, never publication. Only the MediaStore owner can send done=true.
    static void receive(Wire wire, String id, int size, boolean ble, OutputStream output)
            throws IOException, InterruptedException {
        int offset = 0, limit = ble ? BLE_CHUNK : CHUNK;
        MessageDigest hash = digest();
        wire.send(ack(id, 0, false));
        while (offset < size) {
            JSONObject m = wire.next();
            if (m.length() != 4 || !"dropChunk".equals(m.opt("kind")) || !id.equals(m.opt("id")) ||
                    number(m.opt("offset")) != offset || !(m.opt("data") instanceof String))
                throw new Failure("invalid");
            String data = m.optString("data");
            if (data.isEmpty() || data.length() > 4 * ((limit + 2) / 3)) throw new Failure("invalid");
            byte[] bytes;
            try { bytes = Base64.getDecoder().decode(data); }
            catch (IllegalArgumentException invalid) { throw new Failure("invalid"); }
            if (bytes.length == 0 || bytes.length > limit || bytes.length > size - offset ||
                    !Base64.getEncoder().encodeToString(bytes).equals(data)) throw new Failure("invalid");
            output.write(bytes);
            hash.update(bytes);
            offset += bytes.length;
            wire.progress(offset);
            wire.send(ack(id, offset, false));
        }
        JSONObject end = wire.next();
        if (end.length() != 3 || !"dropEnd".equals(end.opt("kind")) || !id.equals(end.opt("id")) ||
                !hex(hash.digest()).equals(end.opt("sha256"))) throw new Failure("invalid");
    }

    // Use a small allowlist for opening. Every other file is available through Downloads.
    static String viewType(String name, InputStream bytes) throws IOException {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".txt")) {
            Reader reader = new InputStreamReader(bytes, StandardCharsets.UTF_8.newDecoder());
            char[] buffer = new char[4096];
            try {
                for (int n; (n = reader.read(buffer)) != -1;)
                    for (int i = 0; i < n; i++) if (buffer[i] == 0) return null;
            } catch (java.nio.charset.CharacterCodingException invalid) { return null; }
            return "text/plain";
        }
        byte[] b = new byte[12];
        int count = 0;
        while (count < b.length) {
            int n = bytes.read(b, count, b.length - count);
            if (n <= 0) break;
            count += n;
        }
        String prefix = new String(b, 0, count, StandardCharsets.ISO_8859_1);
        if (lower.endsWith(".pdf") && prefix.startsWith("%PDF-")) return "application/pdf";
        if ((lower.endsWith(".jpg") || lower.endsWith(".jpeg")) && prefix.startsWith("\u00ff\u00d8\u00ff"))
            return "image/jpeg";
        if (lower.endsWith(".png") && prefix.startsWith("\u0089PNG\r\n\u001a\n")) return "image/png";
        if (lower.endsWith(".webp") && prefix.startsWith("RIFF") && prefix.endsWith("WEBP") && count == 12)
            return "image/webp";
        return null;
    }
}
