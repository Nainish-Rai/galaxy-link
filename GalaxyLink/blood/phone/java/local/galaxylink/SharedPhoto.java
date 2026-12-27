package local.galaxylink;

import android.content.*;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import java.io.IOException;
import java.nio.ByteBuffer;

/** The share target accepts exactly one image and never consults the phone clipboard. */
final class SharedPhoto {
    @SuppressWarnings("deprecation")
    static Uri from(Intent intent) {
        try {
            if (!Intent.ACTION_SEND.equals(intent.getAction()) || intent.getType() == null ||
                    !intent.getType().startsWith("image/")) return null;
            ClipData clip = intent.getClipData();
            if (clip != null && (clip.getItemCount() != 1 || (clip.getDescription().getExtras() != null &&
                    clip.getDescription().getExtras().getBoolean(ClipDescription.EXTRA_IS_SENSITIVE)))) return null;
            Uri stream = Build.VERSION.SDK_INT >= 33 ? intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class)
                    : intent.getParcelableExtra(Intent.EXTRA_STREAM);
            Uri item = clip == null ? null : clip.getItemAt(0).getUri();
            if (stream != null && item != null && !stream.equals(item)) return null;
            Uri uri = stream != null ? stream : item;
            return uri != null && ContentResolver.SCHEME_CONTENT.equals(uri.getScheme()) &&
                    uri.getAuthority() != null && !uri.getAuthority().isEmpty() ? uri : null;
        } catch (RuntimeException invalidExtras) { return null; }
    }

    // Rebuild the request with only the selected content URI. Never forward arbitrary
    // picker extras, intent flags, nested intents, or a persistent write grant.
    static Intent fromPicker(Intent picked) {
        try {
            Intent single = new Intent(Intent.ACTION_SEND).setType("image/*");
            if (picked.getData() != null) single.putExtra(Intent.EXTRA_STREAM, picked.getData());
            single.setClipData(picked.getClipData());
            Uri selected = from(single);
            if (selected == null) return null;
            Intent clean = new Intent(Intent.ACTION_SEND).setType("image/*")
                    .putExtra(Intent.EXTRA_STREAM, selected)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            clean.setClipData(ClipData.newRawUri("Selected photo", selected));
            return clean;
        } catch (RuntimeException malformed) { return null; }
    }

    static Bitmap preview(ByteBuffer source) throws IOException {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(source.duplicate()), (decoder, info, src) -> {
            int width = info.getSize().getWidth(), height = info.getSize().getHeight();
            if (width <= 0 || height <= 0 || (long) width * height > 250000000L)
                throw new IllegalArgumentException();
            double factor = 640.0 / Math.max(width, height);
            if (factor < 1) decoder.setTargetSize(Math.max(1, (int)(factor*width)), Math.max(1, (int)(factor*height)));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
    }
}
