package local.galaxylink;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Typeface;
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

    private int dp(int n) { return Math.round(getResources().getDisplayMetrics().density * n); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setFinishOnTouchOutside(true);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22),dp(20),dp(22),dp(12));
        TextView title = new TextView(this);
        title.setText(R.string.send_mac);
        title.setTextSize(21);
        title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        panel.addView(title);
        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setContentDescription("Shared photo");
        preview.setPadding(0,dp(16),0,0);
        panel.addView(preview, -1, Math.min(dp(212), getResources().getDisplayMetrics().heightPixels / 3));
        detail = new TextView(this);
        detail.setTextSize(15);
        detail.setPadding(0,dp(14),0,dp(12));
        detail.setText("Preparing photo…");
        panel.addView(detail);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.END);
        cancel = new Button(this);
        cancel.setText(android.R.string.cancel);
        cancel.setOnClickListener(v -> finish());
        buttons.addView(cancel);
        send = new Button(this);
        send.setText("Send");
        send.setEnabled(false);
        send.setFilterTouchesWhenObscured(true);
        send.setOnClickListener(v -> submit());
        buttons.addView(send);
        panel.addView(buttons, -1, -2);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        setContentView(scroll);
        getWindow().setLayout(Math.min(dp(380), (int)(getResources().getDisplayMetrics().widthPixels*0.92)), -2);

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
        cancel.setText(android.R.string.ok);
        send.setVisibility(View.GONE);
        preview.setVisibility(View.GONE);
    }

    private final Runnable update = this::refresh;
    private void refresh() {
        detail.removeCallbacks(update);
        if (source == null || isDestroyed() || isFinishing()) return;
        boolean connected = enabled() && Link.connected();
        send.setEnabled(connected && Bridge.unlocked(this));
        detail.setText(!enabled() ? "Turn on clipboard sync in Galaxy Link." : connected ?
                "Replace your Mac clipboard with this photo?" : "Waiting for your Mac…");
        detail.postDelayed(update, 650);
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
