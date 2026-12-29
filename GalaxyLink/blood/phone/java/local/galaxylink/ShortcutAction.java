package local.galaxylink;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.widget.Toast;

/** Private One UI launcher actions. Never accept an image or clipboard data from the launch intent. */
public final class ShortcutAction extends Activity {
    private static final int PICK = 1, PREVIEW = 2;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) return; // Wait for the pending picker or preview result after rotation.
        String action = getIntent().getAction();
        if ("local.galaxylink.MAC_STATUS".equals(action)) {
            if (Bridge.enabled(this, "sync")) {
                Bridge.start(this);
                if (!Link.connected()) Link.retry();
            }
            done("Galaxy Link · " + Link.status());
            return;
        }
        if (!"local.galaxylink.PICK_PHOTO".equals(action)) { finish(); return; }
        if (!Bridge.enabled(this, "sync") || !Bridge.enabled(this, "clip")) {
            done("Enable the connection and clipboard sync in Galaxy Link first.");
            return;
        }
        Bridge.start(this);
        if (Build.VERSION.SDK_INT >= 33 &&
                launchPicker(new Intent(MediaStore.ACTION_PICK_IMAGES))) return;
        if (!launchPicker(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)))
            done("Open Gallery and choose Share → Send to Mac.");
    }

    private boolean launchPicker(Intent picker) {
        try {
            startActivityForResult(picker.setType("image/*"), PICK);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) { return false; }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null) { finish(); return; }
        Intent preview = SharedPhoto.fromPicker(data);
        if (preview == null) { done("Choose one photo to send."); return; }
        try {
            // Keep the picker grant alive until the existing Send to Mac preview finishes.
            startActivityForResult(preview.setClass(this, ShareImage.class), PREVIEW);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            done("Couldn’t open the photo. Try sharing it from Gallery.");
        }
    }

    private void done(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        finish();
    }
}
