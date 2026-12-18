package local.galaxylink;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;
import static local.galaxylink.DropProtocol.*;

/** Main-thread slots, one bounded I/O worker per direction. No file data in logs or preferences. */
final class UniversalDrop {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String CHANNEL = "galaxylink.files";
    private static final int NOTICE = 7242;
    private static final ExecutorService UPLOAD = worker("Upload"), DOWNLOAD = worker("Download");
    private static final Set<String> recent = new LinkedHashSet<>();
    private static Transfer incoming, outgoing;
    private static String feedback = "";
    private static Received latest;

    // A content provider may ignore interruption. Bound queued work and threads
    // even if the user cancels and immediately tries the same provider again.
    private static ExecutorService worker(String direction) {
        return new ThreadPoolExecutor(0,1,15,TimeUnit.SECONDS,new ArrayBlockingQueue<>(1),
                task -> new Thread(task,"GalaxyLink-" + direction));
    }

    static void pick(Activity activity, boolean document) {
        activity.startActivityForResult(new Intent(activity, DropShare.class).setAction(DropShare.PICK)
                .putExtra("document",document), 5319);
    }

    static boolean enabled(Context c, boolean document) {
        return Bridge.enabled(c,"sync") && Bridge.enabled(c,"drop") && (!document || Bridge.enabled(c,"handoff"));
    }

    static boolean available(Context c, boolean document) {
        return Link.connected() && Bridge.continuity && enabled(c, document);
    }

    static boolean busy() { return incoming != null || outgoing != null; }
    static boolean sending() { return outgoing != null; }
    static boolean sending(String id) { return outgoing != null && outgoing.id.equals(id); }
    static String status() {
        if (!busy()) return feedback;
        if (incoming == null) return outgoing.status();
        return outgoing == null ? incoming.status() : incoming.status() + "\n" + outgoing.status();
    }

    static void stateChanged(Context c) {
        if (incoming != null && !incoming.current()) incoming.stop("changed",true);
        if (outgoing != null && !outgoing.current()) outgoing.stop("changed",true);
    }

    static void cancel() {
        if (incoming != null) incoming.stop("canceled",true);
        if (outgoing != null) outgoing.stop("canceled",true);
    }

    static void cancelSend(String id) {
        if (sending(id)) outgoing.stop("canceled",true);
    }

    static String start(Context c, Uri source, String name, int size, boolean document) {
        if (sending() || !available(c, document) || !Bridge.unlocked(c) || !DropShare.granted(c, source)
                || !validName(name) || size < -1 || size > LIMIT) return null;
        Transfer job = new Transfer(c, UUID.randomUUID().toString(), name, size, document, source);
        outgoing = job;
        job.begin();
        return job.id;
    }

    // Only PhonePhotos can mint the source. External shares must still prove
    // a URI grant through start() above and cannot supply their own ID.
    static boolean startPhoto(Context c,String id,PhonePhotos.Source photo) {
        if (sending() || !available(c,false) || !Bridge.unlocked(c) || !validID(id)
                || recent.contains(id) || (incoming!=null && incoming.id.equals(id))
                || photo==null || !photo.current() || photo.uri==null || !validName(photo.name)
                || photo.size<1 || photo.size>LIMIT) return false;
        Transfer job=new Transfer(c,id,photo.name,photo.size,false,photo.uri);
        job.photo=photo;
        if (!job.current() || !Link.send(Bridge.message("photoResult","id",id,"reason","sending"))) return false;
        outgoing=job;
        job.begin();
        return true;
    }

    static void receive(Context c, JSONObject frame) {
        String id = frame.optString("id"), kind = frame.optString("kind");
        if (!validID(id) || !Link.connected()) return;
        Transfer active = incoming != null && incoming.id.equals(id) ? incoming :
                outgoing != null && outgoing.id.equals(id) ? outgoing : null;
        if ("dropStart".equals(kind)) {
            if (active != null) { active.stop("invalid",true); return; }
            try {
                int size = startSize(frame);
                boolean document = frame.optBoolean("document");
                if (!available(c, document)) throw new Failure("unavailable");
                if (incoming != null) throw new Failure("busy");
                if (!recent.add(id)) throw new Failure("invalid");
                if (recent.size() > 256) recent.remove(recent.iterator().next());
                incoming = new Transfer(c, id, frame.optString("name"), size, document, null);
                incoming.begin();
            } catch (Failure e) { reject(id,e.reason); }
        } else if (active != null) {
            if ("dropCancel".equals(kind)) active.stop(frame.optString("reason"),false);
            else if (!active.frames.offer(frame)) active.stop("invalid",true);
        } else if ("dropCancel".equals(kind) && frame.length()==3) {
            // A camera or album request may still be waiting on phone consent.
            PhonePhotos.stopRequest(id,frame.optString("reason"));
        }
    }

    private static void reject(String id, String reason) {
        Link.send(Bridge.message("dropCancel","id",id,"reason",reason));
    }

    private static String failureText(String reason) {
        switch (reason) {
            case "timeout": return "Transfer timed out. Check Downloads before trying again.";
            case "canceled": return "Transfer canceled.";
            case "tooLarge": return "Choose a file up to 256 MiB.";
            case "busy": return "Another transfer is in progress.";
            case "changed": return "File or connection changed. Try again.";
            case "storage": return "Couldn’t read or save this file. Check permissions and storage.";
            case "invalid": return "File verification failed.";
            default: return "Transfer unavailable. Check both devices.";
        }
    }

    private static final class Transfer implements Wire, Runnable {
        final Context app;
        final String id, name;
        final boolean document;
        final Uri source;
        PhonePhotos.Source photo;
        final Link.ImageRoute route = new Link.ImageRoute();
        final BlockingQueue<JSONObject> frames = new ArrayBlockingQueue<>(6);
        Future<?> worker;
        volatile int size, offset;
        volatile long last = SystemClock.elapsedRealtime();
        volatile boolean stopped, committing;
        final Runnable watch = this::checkTimeout;

        Transfer(Context c, String id, String name, int size, boolean document, Uri source) {
            this.app = c.getApplicationContext();
            this.id = id; this.name = name; this.size = size; this.document = document; this.source = source;
        }

        void begin() {
            feedback = "";
            try {
                worker = (source == null ? DOWNLOAD : UPLOAD).submit(this);
                MAIN.postDelayed(watch, IDLE_MS);
            } catch (RejectedExecutionException busy) { complete("busy",true,null); }
        }
        String status() {
            String action = source == null ? "Receiving from Mac" : "Sending to Mac";
            int total = size;
            if (total < 0) return "Preparing file…";
            if (offset == total) return "Verifying transfer…";
            return action + " · " + (offset * 100L / total) + "%";
        }
        boolean current() {
            return !stopped && route.current() && available(app,document) && (photo==null || photo.current());
        }
        void checkTimeout() {
            long left = IDLE_MS - (SystemClock.elapsedRealtime() - last);
            if (left <= 0) stop("timeout",true);
            else MAIN.postDelayed(watch,left);
        }
        // Never publish a canceled pending row. Once the final update has started,
        // allow MediaStore to return its result before reporting the outcome.
        synchronized void stop(String reason, boolean notify) {
            if (stopped || committing) return;
            worker.cancel(true);
            complete(reason, notify, null);
        }
        synchronized void beginCommit() throws Failure {
            if (!current()) throw new Failure("changed");
            committing = true;
        }
        void complete(String error, boolean notify, Received file) {
            if (stopped) return;
            stopped = true;
            MAIN.removeCallbacks(watch);
            if (source == null) incoming = null; else outgoing = null;
            if (photo!=null) photo.release();
            if (error != null) {
                if (notify && route.current()) {
                    reject(id,error);
                    // The source can disappear before a dropStart ever reaches the Mac.
                    if (photo!=null && !started)
                        Link.send(Bridge.message("photoResult","id",id,"reason","failed"));
                }
                feedback = failureText(error);
            } else if (file != null) {
                latest = file;
                feedback = "File saved in Downloads/Galaxy Link.";
                if (route.current()) Link.send(ack(id,size,true));
                notifyReceived(app,document);
            } else feedback = "File received on your Mac.";
            Toast.makeText(app,feedback,Toast.LENGTH_SHORT).show();
        }

        private volatile boolean started;
        @Override public void send(JSONObject frame) throws IOException, InterruptedException {
            if (!route.sendChunk(frame,this::current)) throw new Failure("changed");
            started=true;
        }
        @Override public JSONObject next() throws IOException, InterruptedException {
            JSONObject frame = frames.poll(IDLE_MS,TimeUnit.MILLISECONDS);
            if (frame == null) throw new Failure("timeout");
            if (!current()) throw new Failure("changed");
            last = SystemClock.elapsedRealtime();
            return frame;
        }
        @Override public void progress(int value) { offset = value; }

        @Override public void run() {
            try {
                if (!current()) throw new Failure("changed");
                Received file;
                if (source == null) file = save();
                else { upload(); file = null; }
                MAIN.post(() -> complete(null,false,file));
            } catch (Failure e) {
                MAIN.post(() -> complete(e.reason,true,null));
            } catch (InterruptedException canceled) {
                MAIN.post(() -> complete("canceled",true,null));
            } catch (IOException | RuntimeException e) {
                MAIN.post(() -> complete("storage",true,null));
            }
        }

        private void upload() throws IOException, InterruptedException {
            // Known sizes stream directly. For an unknown provider size, count into
            // an unlinked private file so neither a crash nor cancellation leaves data.
            try (InputStream input = photo==null ? app.getContentResolver().openInputStream(source) : photo.open()) {
                if (input == null) throw new IOException();
                if (size >= 0) {
                    DropProtocol.send(this,id,name,size,document,route.bluetooth(),input);
                    return;
                }
                File scratch = File.createTempFile("drop", ".part", app.getCacheDir());
                try (RandomAccessFile temp = new RandomAccessFile(scratch,"rw")) {
                    if (!scratch.delete()) throw new IOException();
                    byte[] buffer = new byte[CHUNK];
                    int count = 0;
                    for (int n; (n = input.read(buffer)) != -1;) {
                        if (!current()) throw new Failure("changed");
                        if (n == 0 || n > LIMIT - count) throw new Failure("tooLarge");
                        temp.write(buffer,0,n);
                        count += n;
                        last = SystemClock.elapsedRealtime();
                    }
                    size = count;
                    temp.seek(0);
                    try (InputStream cached = new FileInputStream(temp.getFD())) {
                        DropProtocol.send(this,id,name,size,document,route.bluetooth(),cached);
                    }
                } finally { if (scratch.exists()) scratch.delete(); }
            }
        }

        private Received save() throws IOException, InterruptedException {
            ContentResolver resolver = app.getContentResolver();
            ContentValues row = new ContentValues();
            row.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            int dot = name.lastIndexOf('.');
            String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            row.put(MediaStore.MediaColumns.MIME_TYPE, mime == null ? "application/octet-stream" : mime);
            row.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Galaxy Link");
            row.put(MediaStore.MediaColumns.IS_PENDING, 1);
            // Insert only. MediaStore allocates a fresh, collision-safe path. Never
            // query by filename or open a URI supplied by the sender for writing.
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, row);
            if (uri == null) throw new IOException();
            boolean published = false;
            try {
                try (OutputStream output = resolver.openOutputStream(uri,"w")) {
                    if (output == null) throw new IOException();
                    DropProtocol.receive(this,id,size,route.bluetooth(),output);
                }
                String type;
                try (InputStream check = resolver.openInputStream(uri)) {
                    type = check == null || size == 0 || ("txt".equals(ext) && size > 8 * 1024 * 1024)
                            ? null : viewType(name,check);
                }
                row.clear();
                row.put(MediaStore.MediaColumns.IS_PENDING,0);
                beginCommit();
                if (resolver.update(uri,row,null,null) != 1) throw new IOException();
                published = true;
                return new Received(uri,type,document,id,name);
            } finally {
                if (!published) {
                    try { resolver.delete(uri, null, null); } catch (RuntimeException ignored) {}
                }
            }
        }
    }

    private static final class Received {
        final Uri uri;
        final String type, id, name;
        final boolean document;
        Received(Uri uri, String type, boolean document, String id, String name) {
            this.uri = uri; this.type = type; this.document = document;
            this.id = id; this.name = name;
        }
    }
    static boolean hasReceived() { return latest != null; }
    static boolean receivedDocument() { return hasReceived() && latest.document; }
    static String receivedID() { return latest == null ? null : latest.id; }
    static boolean isLatest(String id) { return latest != null && latest.id.equals(id); }

    static void reveal(Activity activity, String selected) {
        if (!isLatest(selected)) {
            Toast.makeText(activity,"Newer transfer received. Check Downloads/Galaxy Link.",Toast.LENGTH_LONG).show();
            return;
        }
        Received file = latest;
        if (!Bridge.unlocked(activity)) return;
        Dialog prompt = new Dialog(activity,android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        prompt.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        Lime ui = new Lime(activity);
        LinearLayout panel = ui.panel(file.document ? "Document from Mac" : "File from Mac");
        ui.append(panel,ui.fileLabel(),16).setText(file.name);
        ui.append(panel,ui.button(file.type == null ? "Show downloads" : "Open with…",true,v -> {
            prompt.dismiss();
            openReceived(activity,file);
        }),24);
        ui.append(panel,ui.button("Cancel",false,v -> prompt.dismiss()),8);
        ui.show(prompt.getWindow(),panel);
        prompt.show();
    }

    private static void openReceived(Activity activity, Received file) {
        if (!Bridge.unlocked(activity)) return;
        if (file != latest) {
            Toast.makeText(activity,"Check Downloads/Galaxy Link for the earlier file.",Toast.LENGTH_LONG).show();
            return;
        }
        try {
            if (file.type != null) {
                Intent open = new Intent(Intent.ACTION_VIEW).setDataAndType(file.uri,file.type)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                activity.startActivity(Intent.createChooser(open,"Open received file"));
            } else activity.startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(activity,"Find this file in Downloads/Galaxy Link.",Toast.LENGTH_LONG).show();
        }
    }

    private static void notifyReceived(Context app, boolean document) {
        try {
            NotificationManager manager = app.getSystemService(NotificationManager.class);
            if (!manager.areNotificationsEnabled()) return;
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,"Universal Drop",
                    NotificationManager.IMPORTANCE_DEFAULT));
            PendingIntent review = PendingIntent.getActivity(app,NOTICE,new Intent(app,Main.class)
                    .setAction("local.galaxylink.FILE."+latest.id)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE);
            Notification notification = new Notification.Builder(app,CHANNEL)
                    .setSmallIcon(R.drawable.tile).setAutoCancel(true)
                    .setContentTitle(document ? "Continue a document from Mac" : "File received from Mac")
                    .setContentText("Saved in Downloads/Galaxy Link. Tap to review.")
                    .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(review).build();
            manager.notify(NOTICE,notification);
        } catch (RuntimeException ignored) { /* The in-app file action remains available. */ }
    }
}
