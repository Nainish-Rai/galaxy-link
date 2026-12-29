package local.galaxylink;

import java.io.*;
import java.util.Arrays;
import java.util.Base64;
import static java.nio.charset.StandardCharsets.UTF_8;

final class FrameReaderChecks {
    private static final int LIMIT = 128 * 1024;

    private static BoundedFrameReader reader(String wire, int chunk) {
        return new BoundedFrameReader(new ByteArrayInputStream(wire.getBytes(UTF_8)) {
            @Override public int read() { throw new AssertionError("Single-byte read"); }
            @Override public int read(byte[] bytes, int start, int len) {
                if (len <= 0) throw new AssertionError("No room for more data");
                return super.read(bytes, start, Math.min(len, chunk));
            }
        }, LIMIT);
    }

    private static void expectFailure(BoundedFrameReader input, Class<?> type) throws Exception {
        try {
            input.read();
            throw new AssertionError("Accepted invalid frame");
        } catch (IOException e) {
            if (e.getClass() != type) throw e;
        }
    }

    private static void verify() throws Exception {
        char[] padding = new char[LIMIT - 4];
        Arrays.fill(padding, 'x');
        String full = new String(padding) + "📷";
        String[] lines = {"", "한글\r", full.substring(0, 8191), full, "after", "", full, "✓"};
        String wire = String.join("\n", lines) + "\n";
        for (int chunk : new int[]{1, 3, 7, 244, 8191, 8192, 8193, 16384, LIMIT + 1}) {
            BoundedFrameReader input = reader(wire, chunk);
            for (String line : lines) {
                if (!line.equals(input.read())) throw new AssertionError("Lost data at chunk " + chunk);
            }
            expectFailure(input, EOFException.class);
            expectFailure(reader(full, chunk), EOFException.class);
            expectFailure(reader(full + "X", chunk), IOException.class);
            BoundedFrameReader overflow = reader("ok\n" + full + "X\nafter\n", chunk);
            if (!"ok".equals(overflow.read())) throw new AssertionError("Lost valid prefix");
            expectFailure(overflow, IOException.class);
        }
        System.out.println("Frame checks passed for bulk reads, UTF-8, split lines, read-ahead, 128 KiB limit and EOF");
    }

    // Previous line reader, retained only to compare the same synthetic workload.
    private static String previous(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            int ch = input.read();
            if (ch == '\n') return new String(out.toByteArray(), UTF_8);
            if (ch < 0) throw new EOFException();
            if (out.size() == LIMIT) throw new IOException("Frame too large");
            out.write(ch);
        }
    }

    private static long measure(byte[] wire, String line, int count, boolean legacy) throws IOException {
        ByteArrayInputStream source = new ByteArrayInputStream(wire);
        InputStream old = legacy ? new BufferedInputStream(source) : null;
        BoundedFrameReader current = legacy ? null : new BoundedFrameReader(source, LIMIT);
        long start = System.nanoTime();
        for (int i = 0; i < count; i++) {
            if (!line.equals(legacy ? previous(old) : current.read())) throw new AssertionError("Wrong frame");
        }
        return System.nanoTime() - start;
    }

    private static void benchmark(String line, int count) throws IOException {
        String[] frames = new String[count];
        Arrays.fill(frames, line);
        byte[] wire = (String.join("\n", frames) + "\n").getBytes(UTF_8);
        long[] old = new long[5], current = new long[5];
        for (int i = -2; i < old.length; i++) {
            long first = measure(wire, line, count, i % 2 == 0);
            long second = measure(wire, line, count, i % 2 != 0);
            if (i >= 0) {
                old[i] = i % 2 == 0 ? first : second;
                current[i] = i % 2 == 0 ? second : first;
            }
        }
        Arrays.sort(old);
        Arrays.sort(current);
        System.out.printf("Host JVM median of 5, %d × %d bytes including LF. Previous %.3f ms, buffered %.3f ms%n",
                count, wire.length / count, old[2] / 1e6, current[2] / 1e6);
    }

    public static void main(String[] args) throws Exception {
        verify();
        if (args.length == 1 && "--benchmark".equals(args[0])) {
            benchmark("{\"kind\":\"ping\"}", 250000);
            benchmark("{\"kind\":\"dropChunk\",\"id\":\"synthetic\",\"offset\":0,\"data\":\"" +
                    Base64.getEncoder().encodeToString(new byte[32768]) + "\"}", 384);
        }
    }
}
