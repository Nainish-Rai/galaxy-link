package local.galaxylink;

import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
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
    private boolean document;
    private TextView detail, nameLabel;
    private Button submit, cancel;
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

    private int dp(int n) { return Math.round(getResources().getDisplayMetrics().density * n); }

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
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22),dp(20),dp(22),dp(12));
        TextView title = new TextView(this);
        title.setText(document ? "Continue on Mac" : "Drop to Mac");
        title.setTextSize(21);
        title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        panel.addView(title);
        nameLabel = new TextView(this);
        nameLabel.setTextSize(16);
        nameLabel.setPadding(0,dp(16),0,0);
        panel.addView(nameLabel);
        detail = new TextView(this);
        detail.setText("Checking file…");
        detail.setTextSize(15);
        detail.setPadding(0,dp(8),0,dp(14));
        panel.addView(detail);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.END);
        cancel = new Button(this);
        cancel.setText(android.R.string.cancel);
        cancel.setOnClickListener(v -> {
            if (active != null) UniversalDrop.cancelSend(active);
            finish();
        });
        buttons.addView(cancel);
        submit = new Button(this);
        submit.setText("Send");
        submit.setEnabled(false);
        submit.setFilterTouchesWhenObscured(true);
        submit.setOnClickListener(v -> send());
        buttons.addView(submit);
        panel.addView(buttons,-1,-2);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        setContentView(scroll);
        getWindow().setLayout(Math.min(dp(380),(int)(getResources().getDisplayMetrics().widthPixels*0.92)),-2);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if (request != SELECT || result != RESULT_OK) { finish(); return; }
        inspect(source(data,true));
    }

    private void inspect(Uri selected) {
        if (!granted(this,selected)) { error("Choose a single file in My Files and share it again."); return; }
        if (!UniversalDrop.enabled(this,document)) { error("Enable Universal Drop and the connection in Galaxy Link."); return; }
        uri = selected;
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
            if (count > DropProtocol.LIMIT) { runOnUiThread(() -> error("Choose a file up to 256 MiB.")); return; }
            if (count < -1 || !DropProtocol.validName(filename)) throw new IllegalArgumentException();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                name = filename;
                size = (int)count;
                nameLabel.setText(name + (size < 0 ? "" : "\n" + android.text.format.Formatter.formatFileSize(this,size)));
                refresh();
            });
        } catch (RuntimeException unreadable) { runOnUiThread(() -> error("Can’t read this file. Choose a different file.")); }
    }

    private void error(String message) {
        if (isFinishing() || isDestroyed()) return;
        detail.removeCallbacks(tick);
        detail.setText(message);
        submit.setVisibility(View.GONE);
        cancel.setText(android.R.string.ok);
    }

    private void refresh() {
        detail.removeCallbacks(tick);
        if (isFinishing() || isDestroyed()) return;
        if (active != null) {
            if (!UniversalDrop.sending(active)) { finish(); return; }
            submit.setVisibility(View.GONE);
            detail.setText(UniversalDrop.status());
        } else if (name != null) {
            boolean ready = UniversalDrop.available(this,document) && !UniversalDrop.sending();
            submit.setEnabled(ready && Bridge.unlocked(this));
            detail.setText(!UniversalDrop.enabled(this,document) ? "Check sharing settings in Galaxy Link." :
                    !ready ? "Waiting for Universal Drop on your Mac…" :
                    "Send a copy of the original file, including metadata, to your paired Mac?\n" + Link.status());
        } else return;
        detail.postDelayed(tick,500);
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
