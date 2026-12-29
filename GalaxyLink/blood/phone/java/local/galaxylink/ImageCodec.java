package local.galaxylink;

import android.content.ClipData;
import android.content.ContentResolver;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.net.Uri;
import java.io.*;
import java.nio.ByteBuffer;

/** Read only the copied item. Send fresh, oriented pixels without a source URI or EXIF. */
final class ImageCodec {
    static final int MAX_SOURCE = 32 * 1024 * 1024;
    static final int MAX_IMAGE = 8 * 1024 * 1024;
    static final int MAX_BLE = 256 * 1024;

    private static final class Buffer extends ByteArrayOutputStream {
        ByteBuffer bytes() { return ByteBuffer.wrap(buf, 0, count); }
    }

    static Uri contentUri(ClipData clip, boolean lookForImage) {
        // Some sources put the caption first and the actual image in a second item.
        int count = lookForImage ? clip.getItemCount() : Math.min(1, clip.getItemCount());
        for (int i=0; i<count; i++) {
            Uri uri = clip.getItemAt(i).getUri();
            if (uri != null && ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) return uri;
        }
        return null;
    }

    static ByteBuffer read(ContentResolver resolver, Uri uri, boolean declaredImage) throws IOException {
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) throw new IOException();
        if (!declaredImage) {
            String type = resolver.getType(uri);
            if (type != null && !type.startsWith("image/") && !type.equals("application/octet-stream"))
                throw new IOException();
        }
        return readAsset(resolver.openAssetFileDescriptor(uri, "r"));
    }

    static ByteBuffer readAsset(AssetFileDescriptor descriptor) throws IOException {
        try (AssetFileDescriptor asset = descriptor) {
            if (asset == null || asset.getLength() > MAX_SOURCE) throw new IOException();
            try (InputStream in = asset.createInputStream()) {
                return readBounded(in);
            }
        }
    }

    static ByteBuffer readBounded(InputStream in) throws IOException {
        Buffer out = new Buffer();
        byte[] chunk = new byte[32768];
        for (int n; (n = in.read(chunk)) > 0;) {
            if (n > MAX_SOURCE - out.size()) throw new IOException();
            out.write(chunk, 0, n);
        }
        if (out.size() == 0) throw new IOException();
        return out.bytes();
    }

    // A noisy 12 MP PNG can exceed the wire budget several times over. Count
    // the overflow to choose a smaller size without retaining all those bytes.
    private static final class Compressed extends OutputStream {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final int limit;
        int count;
        Compressed(int limit) { this.limit = limit; }
        public void write(int value) {
            if (++count <= limit) bytes.write(value);
        }
        public void write(byte[] data, int offset, int length) {
            count += length;
            if (count <= limit) bytes.write(data, offset, length);
        }
    }

    static byte[] encode(ByteBuffer source, boolean bluetooth) throws IOException {
        int edge = bluetooth ? 1280 : 4096;
        int limit = bluetooth ? MAX_BLE : MAX_IMAGE;
        boolean[] lossless = {false};
        Bitmap bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(source), (decoder, info, src) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            if (w <= 0 || h <= 0 || (long) w * h > 250000000L) throw new IllegalArgumentException();
            double scale = Math.min((double) edge / Math.max(w, h), Math.sqrt(12582912.0 / ((long) w * h)));
            if (scale < 1) decoder.setTargetSize(Math.max(1, (int)(w * scale)), Math.max(1, (int)(h * scale)));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
            lossless[0] = "image/png".equals(info.getMimeType());
        });
        try {
            boolean png = bitmap.hasAlpha() || lossless[0];
            while (true) {
                Compressed output = new Compressed(limit);
                if (!bitmap.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG,
                        bluetooth ? 85 : 94, output)) throw new IOException();
                if (output.count <= limit) return output.bytes.toByteArray();
                if (png && !bitmap.hasAlpha()) {
                    png = false;
                    continue;
                }
                double scale = Math.min(0.8, Math.sqrt((double)limit / output.count) * 0.9);
                Bitmap small = Bitmap.createScaledBitmap(bitmap, Math.max(1, (int)(bitmap.getWidth()*scale)),
                        Math.max(1, (int)(bitmap.getHeight()*scale)), true);
                if (small == bitmap) throw new IOException();
                bitmap.recycle();
                bitmap = small;
            }
        } finally { bitmap.recycle(); }
    }

    // The diagnostic creates its own input and never calls ClipboardManager.
    static ByteBuffer testSource() throws IOException {
        Bitmap bitmap = Bitmap.createBitmap(384, 256, Bitmap.Config.ARGB_8888);
        try {
            int[] row = new int[384];
            java.util.Random random = new java.util.Random(42);
            for (int y = 0; y < 256; y++) {
                for (int x = 0; x < row.length; x++)
                    row[x] = 0x80000000 | (random.nextInt(256) << 16) | (y << 8) | (x & 255);
                bitmap.setPixels(row, 0, row.length, 0, y, row.length, 1);
            }
            Buffer data = new Buffer();
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, data)) throw new IOException();
            return data.bytes();
        } finally { bitmap.recycle(); }
    }
}
