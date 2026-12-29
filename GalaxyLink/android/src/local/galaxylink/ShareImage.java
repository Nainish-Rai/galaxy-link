package local.galaxylink;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.*;

/** Preview the granted image before allowing a third-party intent to change the Mac clipboard. */
public final class ShareImage extends Activity {
    private static final ExecutorService LOADER = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), r -> new Thread(r, "GalaxyLink-Preview"),
            new ThreadPoolExecutor.AbortPolicy());
    private ImageView preview;
    private TextView detail;
    private Button send, cancel;
    private ByteBuffer source;
    private Future<?> task;

    private boolean resumed;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setFinishOnTouchOutside(true);
        Lime ui = new Lime(this);
        LinearLayout panel = ui.panel(getString(R.string.send_mac));
        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setContentDescription("Shared photo");
        preview.setBackground(ui.round(ui.surface, 16));
        preview.setClipToOutline(true);
        ui.append(panel,preview,16).getLayoutParams().height =
                Math.min(ui.dp(240), getResources().getDisplayMetrics().heightPixels / 3);
        detail = ui.append(panel,ui.text("Preparing photo…",16,ui.fg2,400),16);
        detail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        send = ui.append(panel,ui.button("Copy to Mac",true,v -> submit()),24);
        send.setEnabled(false);
        cancel = ui.append(panel,ui.button("Cancel",false,v -> finish()),8);
        ui.show(getWindow(),panel);

        Uri uri = SharedPhoto.from(getIntent());
        if (uri == null || checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            error("Choose one photo in Gallery and share it again.");
            return;
        }
        if (!enabled()) { error("Turn on the connection and clipboard sync in Galaxy Link first."); return; }
        Bridge.start(this);
        Link.retry();
        try {
            task = LOADER.submit(() -> load(uri));
        } catch (RejectedExecutionException busy) { error("Another photo is loading. Try again in a moment."); }
    }

    private boolean enabled() { return Bridge.enabled(this,"sync") && Bridge.enabled(this,"clip"); }

    private void load(Uri uri) {
        try {
            // The temporary URI grant may end as soon as this activity finishes.
            // Preview and send the same bounded snapshot, even if the provider changes.
            ByteBuffer bytes = ImageCodec.read(getContentResolver(), uri, true);
            Bitmap thumb = SharedPhoto.preview(bytes);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) { thumb.recycle(); return; }
                source = bytes;
                preview.setImageBitmap(thumb);
                refresh();
            });
        } catch (IOException | RuntimeException e) {
            runOnUiThread(() -> error("Couldn’t open the photo. Share an image up to 32 MB."));
        }
    }

    private void error(String reason) {
        if (isDestroyed() || isFinishing()) return;
        detail.setText(reason);
        cancel.setText("Close");
        send.setVisibility(View.GONE);
        preview.setVisibility(View.GONE);
    }

    private final Runnable update = this::refresh;
    private void refresh() {
        detail.removeCallbacks(update);
        if (!resumed || source == null || isDestroyed() || isFinishing()) return;
        boolean connected = enabled() && Link.connected();
        send.setEnabled(connected && Bridge.unlocked(this));
        Lime.message(detail,!enabled() ? "Turn on clipboard sync in Galaxy Link." : connected ?
                "Replace your Mac clipboard with this photo?" : "Waiting for your Mac…");
        detail.postDelayed(update, 650);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        refresh();
    }

    @Override protected void onPause() {
        resumed = false;
        detail.removeCallbacks(update);
        super.onPause();
    }

    private void submit() {
        if (source == null || !hasWindowFocus() || !Bridge.unlocked(this) || !enabled()) return;
        if (!ImageTransfer.share(this, source)) { refresh(); return; }
        send.setEnabled(false);
        source = null;
        finish();
    }

    @Override protected void onDestroy() {
        if (task != null) task.cancel(true);
        detail.removeCallbacks(update);
        source = null;
        super.onDestroy();
    }
}
