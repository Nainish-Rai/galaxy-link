package local.galaxylink;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** One per authenticated stream. A frame ends with LF and its size is measured in bytes. */
final class BoundedFrameReader {
    private final InputStream input;
    private final int capacity;
    private byte[] buffer;
    private int start, end;

    BoundedFrameReader(InputStream input, int maxBytes) {
        if (maxBytes < 0 || maxBytes == Integer.MAX_VALUE) throw new IllegalArgumentException();
        this.input = input;
        capacity = maxBytes + 1; // A full-size frame still needs space for its LF.
        buffer = new byte[Math.min(8192, capacity)];
    }

    String read() throws IOException {
        int scan = start;
        while (true) {
            for (; scan < end; scan++) {
                if (buffer[scan] == '\n') {
                    String frame = new String(buffer, start, scan - start, StandardCharsets.UTF_8);
                    start = scan + 1;
                    return frame;
                }
            }

            // Compact only a split frame and skip its already scanned prefix on refill.
            if (start != 0) {
                end -= start;
                if (end != 0) System.arraycopy(buffer, start, buffer, 0, end);
                start = 0;
            }
            if (end == capacity) throw new IOException("Frame too large");
            if (end == buffer.length) buffer = Arrays.copyOf(buffer, end + Math.min(end, capacity - end));
            scan = end;
            int count = input.read(buffer, end, buffer.length - end);
            if (count < 0) throw new EOFException();
            if (count == 0) throw new IOException("Empty read");
            end += count;
        }
    }
}
