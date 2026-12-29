package local.galaxylink;

import com.google.zxing.*;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.Collections;
import java.util.Map;

/** Finds a QR code in one camera frame. ZXing does the reading. Nothing leaves the phone. */
final class QrReader {
    private static final Map<DecodeHintType, ?> CAREFULLY = Collections.singletonMap(DecodeHintType.TRY_HARDER, true);
    private final QRCodeReader reader = new QRCodeReader();
    private byte[] tight = {};

    /** The code's text, or null. `gray` holds rows of `stride` bytes. */
    String read(byte[] gray, int width, int height, int stride) {
        if (stride != width) {
            if (tight.length != width * height) tight = new byte[width * height];
            for (int y = 0; y < height; y++) System.arraycopy(gray, y * stride, tight, y * width, width);
            gray = tight;
        }
        LuminanceSource source = new PlanarYUVLuminanceSource(gray, width, height, 0, 0, width, height, false);
        // Local contrast copes with shadows and glare. One threshold copes with a small, dim code.
        String text = read(new HybridBinarizer(source));
        return text != null ? text : read(new GlobalHistogramBinarizer(source));
    }

    private String read(Binarizer picture) {
        try { return reader.decode(new BinaryBitmap(picture), CAREFULLY).getText(); }
        catch (ReaderException | RuntimeException none) { return null; }
        finally { reader.reset(); }
    }
}
