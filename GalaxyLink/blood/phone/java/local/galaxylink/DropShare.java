package local.galaxylink;

import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;
import java.text.Normalizer;
import java.util.concurrent.*;

/** One granted file and one user decision. This activity never reads clipboard content. */
public final class DropShare extends Activity {
    static final String PICK = "local.galaxylink.PICK_DROP";
    private static final int SELECT = 12;
    private static final ExecutorService LOOKUP = new ThreadPoolExecutor(0,1,10,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), r -> new Thread(r,"GalaxyLink-FileInfo"));
    private boolean document, resumed;
    private TextView detail, nameLabel;
    private Button submit, nearby, cancel;
    private Uri uri;
    private String name, active;
    private int size;
    private Future<?> lookup;
    private final Runnable tick = this::refresh;

    static boolean granted(Context c, Uri uri) {
        try {
            return uri != null && "content".equals(uri.getScheme()) && uri.getAuthority() != null &&
                    !uri.getAuthority().isEmpty() && uri.getUserInfo() == null &&
                    c.checkUriPermission(uri,android.os.Process.myPid(),android.os.Process.myUid(),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException malformed) { return false; }
    }

    @SuppressWarnings("deprecation")
    static Uri source(Intent intent, boolean picker) {
        try {
            if (intent == null || (intent.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0 ||
                    (!picker && !Intent.ACTION_SEND.equals(intent.getAction()))) return null;
            Uri stream = picker ? intent.getData() : Build.VERSION.SDK_INT >= 33 ?
                    intent.getParcelableExtra(Intent.EXTRA_STREAM,Uri.class) : intent.getParcelableExtra(Intent.EXTRA_STREAM);
            ClipData clip = intent.getClipData();
            if (clip != null) {
                if (clip.getItemCount() != 1 || clip.getItemAt(0).getIntent() != null ||
                        (clip.getDescription().getExtras() != null &&
                         clip.getDescription().getExtras().getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))) return null;
                Uri item = clip.getItemAt(0).getUri();
                if (item == null || (stream != null && !stream.equals(item))) return null;
                stream = item;
            }
            if (!picker && intent.getData() != null && !intent.getData().equals(stream)) return null;
            return stream;
        } catch (RuntimeException malformed) { return null; }
    }

    @SuppressWarnings("deprecation")
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setFinishOnTouchOutside(false);
        boolean picker = PICK.equals(getIntent().getAction()) && getPackageName().equals(getCallingPackage());
        document = picker && getIntent().getBooleanExtra("document",false);
        buildView();
        if (state != null) {
            active = state.getString("sending");
            if (active != null) { refresh(); return; }
            if (picker) {
                Uri previous = Build.VERSION.SDK_INT >= 33 ? state.getParcelable("selected",Uri.class) : state.getParcelable("selected");
                if (previous != null) inspect(previous);
                return;
            }
        }
        if (!picker) { inspect(source(getIntent(),false)); return; }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(intent, SELECT); }
        catch (ActivityNotFoundException | SecurityException unavailable) { error("Use Share → Drop to Mac in My Files."); }
    }

    private void buildView() {
        Lime ui = new Lime(this);
        LinearLayout panel = ui.panel(document ? "Continue on Mac" : "Drop to Mac");
        nameLabel = ui.append(panel,ui.fileLabel(),16);
        nameLabel.setVisibility(View.GONE);
        detail = ui.append(panel,ui.text("Checking file…",16,ui.fg2,400),16);
        detail.setFontFeatureSettings("tnum");
        detail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        submit = ui.append(panel,ui.button("Send file",true,v -> send()),24);
        submit.setEnabled(false);
        nearby = ui.append(panel,ui.button("Send with Quick Share",false,v -> quickShare()),8);
        nearby.setVisibility(View.GONE);
        cancel = ui.append(panel,ui.button("Cancel",false,v -> {
            if (active != null) UniversalDrop.cancelSend(active);
            finish();
        }),8);
        ui.show(getWindow(),panel);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if (request != SELECT || result != RESULT_OK) { finish(); return; }
        inspect(source(data,true));
    }

    private void inspect(Uri selected) {
        if (!granted(this,selected)) { error("Choose a single file in My Files and share it again."); return; }
        uri = selected;
        nearby.setVisibility(document ? View.GONE : View.VISIBLE);
        if (!UniversalDrop.enabled(this,document)) { error("Enable Universal Drop and the connection in Galaxy Link."); return; }
        Bridge.start(this);
        Link.retry();
        try { lookup = LOOKUP.submit(this::readDetails); }
        catch (RejectedExecutionException busy) { error("Another file is loading. Try again in a moment."); }
    }

    private void readDetails() {
        String[] fields = {OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        try (Cursor cursor = getContentResolver().query(uri,fields,null,null,null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IllegalArgumentException();
            String filename = Normalizer.normalize(cursor.getString(cursor.getColumnIndexOrThrow(fields[0])),
                    Normalizer.Form.NFC);
            int index = cursor.getColumnIndex(fields[1]);
            long count = index < 0 || cursor.isNull(index) ? -1 : cursor.getLong(index);
            if (count > DropProtocol.LIMIT) { runOnUiThread(() -> error(document
                    ? "Choose a file up to 256 MiB." : "This file is over 256 MiB. Send it with Quick Share.")); return; }
            if (count < -1 || !DropProtocol.validName(filename)) throw new IllegalArgumentException();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                name = filename;
                size = (int)count;
                nameLabel.setVisibility(View.VISIBLE);
                nameLabel.setText(name + (size < 0 ? "" : "\n" + android.text.format.Formatter.formatFileSize(this,size)));
                refresh();
            });
        } catch (RuntimeException unreadable) { runOnUiThread(() -> {
            nearby.setVisibility(View.GONE);
            error("Can’t read this file. Choose a different file.");
        }); }
    }

    private void error(String message) {
        if (isFinishing() || isDestroyed()) return;
        detail.removeCallbacks(tick);
        detail.setText(message);
        submit.setVisibility(View.GONE);
        cancel.setText("Close");
    }

    private void refresh() {
        detail.removeCallbacks(tick);
        if (!resumed || isFinishing() || isDestroyed()) return;
        if (active != null) {
            if (!UniversalDrop.sending(active)) { finish(); return; }
            submit.setVisibility(View.GONE);
            nearby.setVisibility(View.GONE);
            Lime.message(detail,UniversalDrop.status());
        } else if (name != null) {
            boolean ready = UniversalDrop.available(this,document) && !UniversalDrop.sending();
            submit.setEnabled(ready && Bridge.unlocked(this));
            Lime.message(detail,!UniversalDrop.enabled(this,document) ? "Check sharing settings in Galaxy Link." :
                    !ready ? "Waiting for Universal Drop on your Mac…" :
                    !document && !new Link.ImageRoute().wifi() ?
                    "This connection is slow for large files. Quick Share is faster when your Mac is nearby.\n\n" + Link.status() :
                    "Your Mac will receive the original file, including metadata.\n\n" + Link.status());
        } else return;
        detail.postDelayed(tick,500);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (active != null || submit.getVisibility() == View.VISIBLE) refresh();
    }

    @Override protected void onPause() {
        resumed = false;
        detail.removeCallbacks(tick);
        super.onPause();
    }

    private void quickShare() {
        if (active != null || uri == null || !hasWindowFocus()) return;
        QuickShare.sendOrSay(this,new java.util.ArrayList<>(java.util.Collections.singletonList(uri)));
        finish();
    }

    private void send() {
        if (active != null || name == null || !hasWindowFocus() || !Bridge.unlocked(this)) return;
        active = UniversalDrop.start(this,uri,name,size,document);
        if (active == null) { error("Couldn’t send. Check the connection and share the file again."); return; }
        refresh();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("sending",active);
        state.putParcelable("selected",uri);
    }

    @Override protected void onDestroy() {
        if (lookup != null) lookup.cancel(true);
        if (detail != null) detail.removeCallbacks(tick);
        if (isFinishing() && active != null) UniversalDrop.cancelSend(active);
        super.onDestroy();
    }
}
