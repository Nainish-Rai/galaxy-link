package local.galaxylink;

import android.content.Context;
import android.net.Uri;
import android.os.*;
import android.util.Base64;
import java.io.IOException;
import java.nio.ByteBuffer;
import android.widget.Toast;
import java.util.UUID;
import java.util.concurrent.*;
import org.json.JSONObject;

/** One bounded in-memory transfer. A new copy supersedes unfinished work. */
final class ImageTransfer implements Runnable {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Executor WORKER = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), r -> new Thread(r, "GalaxyLink-Image"),
            new ThreadPoolExecutor.DiscardOldestPolicy());
    private static volatile ImageTransfer pending;
    private final Link.ImageRoute route = new Link.ImageRoute();
    private final ArrayBlockingQueue<Integer> progress = new ArrayBlockingQueue<>(1);
    private final String id = UUID.randomUUID().toString();
    private final Context app;
    private final Uri uri;
    private final boolean declaredImage, diagnostic, fromShare;
    private ByteBuffer sharedBytes;

    private ImageTransfer(Context context, Uri uri, boolean declaredImage, boolean diagnostic, ByteBuffer sharedBytes) {
        this.app = context.getApplicationContext();
        this.uri = uri;
        this.declaredImage = declaredImage;
        this.diagnostic = diagnostic;
        this.fromShare = sharedBytes != null;
        this.sharedBytes = sharedBytes;
    }

    static String start(Context context, Uri uri, boolean declaredImage) {
        if (uri == null) return "The source app did not provide an image";
        ImageTransfer next = new ImageTransfer(context, uri, declaredImage, false, null);
        if (!next.route.current()) return "Connect to your Mac first";
        cancel();
        pending = next;
        WORKER.execute(next);
        return "Sending image to Mac";
    }

    static boolean share(Context context, ByteBuffer source) {
        ImageTransfer next = new ImageTransfer(context, null, true, false, source);
        if (!next.route.current() || source == null || !source.hasRemaining()) return false;
        cancel();
        pending = next;
        WORKER.execute(next);
        Bridge.result = "Sending photo to Mac";
        return true;
    }

    static void test(Context context) {
        ImageTransfer test = new ImageTransfer(context, null, false, true, null);
        if (pending != null || !test.route.current() || test.route.bluetooth()) return;
        pending = test;
        WORKER.execute(test);
    }

    static void cancel() {
        ImageTransfer old = pending;
        pending = null;
        if (old != null) old.progress.offer(-1);
    }

    static void ack(JSONObject msg) {
        ImageTransfer job = pending;
        if (job == null) return;
        if (job.id.equals(msg.optString("imageProgress"))) {
            job.progress.offer(msg.optInt("offset",-1));
        } else if (job.id.equals(msg.optString(job.diagnostic ? "imageTest" : "image"))) {
            if (!job.diagnostic) {
                Bridge.acknowledged++;
                Bridge.result = "Mac received the image";
                if (job.fromShare) Toast.makeText(job.app, "Ready to paste on your Mac", Toast.LENGTH_SHORT).show();
            }
            cancel();
        }
    }

    private boolean current() {
        return pending == this && route.current() && Bridge.enabled(app,"sync") && Bridge.enabled(app,"clip");
    }

    private void failed(String reason) {
        if (pending != this) return;
        if (!diagnostic) Bridge.result = reason;
        if (fromShare) Toast.makeText(app, "Photo not confirmed. Share it again.", Toast.LENGTH_LONG).show();
        cancel();
    }

    private byte[] encode() throws IOException {
        ByteBuffer input;
        if (diagnostic) input = ImageCodec.testSource();
        else if (fromShare) {
            input = sharedBytes;
            sharedBytes = null;
        } else input = ImageCodec.read(app.getContentResolver(), uri, declaredImage);
        return ImageCodec.encode(input, route.bluetooth());
    }

    public void run() {
        try {
            String kind = diagnostic ? "imageTest" : "image";
            if (!route.sendChunk(Bridge.message(kind,"id",id,"start",true),this::current))
                throw new IOException();
            byte[] bytes = encode();
            int chunk = route.bluetooth() ? 4096 : 32768;
            for (int offset = 0; offset < bytes.length;) {
                int length = Math.min(bytes.length - offset, chunk);
                String data = Base64.encodeToString(bytes, offset, length, Base64.NO_WRAP);
                if (!route.sendChunk(Bridge.message(kind,
                        "id",id,"offset",offset,"size",bytes.length,"data",data), this::current))
                    throw new IOException();
                offset += length;
                // One BLE chunk in flight. Otherwise a slow GATT link can starve the heartbeat.
                if (route.bluetooth() && offset < bytes.length &&
                        !Integer.valueOf(offset).equals(progress.poll(12, TimeUnit.SECONDS))) throw new IOException();
            }
            MAIN.postDelayed(() -> failed("Image not confirmed. Try Copy to Mac again."), 35000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            MAIN.post(() -> failed("Image transfer interrupted"));
        } catch (IOException | RuntimeException e) {
            MAIN.post(() -> failed("Could not send this image. Copy it again and try Copy to Mac."));
        }
    }
}
