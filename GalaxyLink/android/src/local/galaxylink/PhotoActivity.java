package local.galaxylink;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.WindowManager;
import android.widget.*;

/** An explicit, local decision is required for every camera or album request. */
public final class PhotoActivity extends Activity {
    private static final int ACCESS=1, CAPTURE=2;
    private String id;
    private boolean camera, submitted;
    private Button allow, reselect;
    private int stage;

    static boolean access(Context c) {
        return c.checkSelfPermission(Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES
                : Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED ||
                partial(c);
    }

    private static boolean partial(Context c) {
        return Build.VERSION.SDK_INT >= 34 &&
                c.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED &&
                c.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED;
    }

    private boolean allowed() {
        return camera ? checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED : access(this);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        id=getIntent().getStringExtra("id");
        String action=PhonePhotos.action(id);
        if (action==null) {
            Toast.makeText(this,"Photo request expired. Try again from your Mac.",Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        camera="camera".equals(action);
        if (state!=null) stage=state.getInt("stage");
        Lime ui = new Lime(this);
        LinearLayout panel = ui.panel(camera ? "Take a photo for Mac" : "Share recent photos");
        String explanation = camera
                ? "Confirm a photo in Camera to send the original to your Mac. Galaxy Link only keeps a temporary copy."
                : "Your Mac can preview and save up to 12 recent photos you allow. Access ends after five minutes or when the connection changes.";
        ui.append(panel,ui.text(explanation,16,ui.fg2,400),16);
        ui.append(panel,ui.text("Originals may include location and other metadata.",14,ui.fg2,400),12);
        ui.append(panel,ui.text(Link.status(),14,ui.fg3,500),12);
        allow = ui.append(panel,ui.button(camera ? "Open camera" : "Share photos",true,v -> approve(false)),24);
        if (!camera && partial(this)) {
            reselect = ui.append(panel,ui.button("Change selected photos",false,v -> approve(true)),8);
        }
        ui.append(panel,ui.button("Cancel",false,v -> finish()),8);
        ui.show(getWindow(),panel);
        ready(stage==0);
    }

    private void ready(boolean enabled) {
        allow.setEnabled(enabled);
        if (reselect!=null) reselect.setEnabled(enabled);
    }

    private void approve(boolean select) {
        if (stage!=0 || !hasWindowFocus() || !Bridge.unlocked(this)) return;
        if (PhonePhotos.action(id)==null) { finish(); return; }
        ready(false);
        if (allowed() && !select) { begin(); return; }
        stage=ACCESS;
        String[] permissions;
        if (camera) permissions=new String[]{Manifest.permission.CAMERA};
        else if (Build.VERSION.SDK_INT>=34) permissions=new String[]{Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        else if (Build.VERSION.SDK_INT>=33) permissions=new String[]{Manifest.permission.READ_MEDIA_IMAGES};
        else permissions=new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
        requestPermissions(permissions,ACCESS);
    }

    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(request,permissions,results);
        if (request!=ACCESS || stage!=ACCESS) return;
        if (!allowed() || results.length==0) {
            PhonePhotos.cancel(id,"denied");
            Toast.makeText(this,"Allow access in Galaxy Link permissions and try again.",Toast.LENGTH_LONG).show();
            finish();
        } else begin();
    }

    private void begin() {
        if (PhonePhotos.action(id)==null || !Bridge.unlocked(this)) { finish(); return; }
        if (!camera) {
            submitted=true;
            PhonePhotos.shareRecent(id);
            finish();
            return;
        }
        try {
            Uri output=PhonePhotos.capture(id);
            Intent intent=new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                    .putExtra(MediaStore.EXTRA_OUTPUT,output)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri("Photo",output));
            stage=CAPTURE;
            startActivityForResult(intent,CAPTURE);
        } catch (RuntimeException | java.io.IOException error) {
            PhonePhotos.cancel(id,"failed");
            Toast.makeText(this,"Couldn’t open the camera.",Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (stage!=CAPTURE || request!=CAPTURE) return;
        // Ignore all returned extras and URIs. Only our own capture grant is a source.
        if (result==RESULT_OK && Bridge.unlocked(this)) {
            submitted=true;
            PhonePhotos.captured(id);
        }
        finish();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("stage",stage);
    }

    @Override protected void onDestroy() {
        if (isFinishing() && !submitted) PhonePhotos.cancel(id,"canceled");
        super.onDestroy();
    }
}
