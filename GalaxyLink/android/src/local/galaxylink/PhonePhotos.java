package local.galaxylink;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Size;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;
import static android.provider.MediaStore.MediaColumns.*;

/** All decisions and request lifetimes live on the main thread. One bounded
 * worker prepares thumbnails. No URI, media ID or path is sent to the Mac. */
final class PhonePhotos {
    private static final int NOTICE=7251;
    private static final String CHANNEL="galaxylink.photos";
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final ExecutorService IO=new ThreadPoolExecutor(0,1,15,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1),r->new Thread(r,"GalaxyLink-Photos"));
    private static final PhotoRequests<Picture> requests=new PhotoRequests<>();
    private static volatile Request pending;

    private static final class Request {
        final Context app;
        final String id, action;
        final Object session=Link.sessionKey();
        final Link.ImageRoute route=new Link.ImageRoute();
        final long end=SystemClock.elapsedRealtime()+PhotoRequests.REVIEW_MS;
        final CancellationSignal signal=new CancellationSignal();
        Uri output;
        boolean preparing;
        final Runnable timeout=()->finish(this,"expired");

        Request(Context c,String id,String action) {
            this.app=c.getApplicationContext(); this.id=id; this.action=action;
        }
        boolean current() {
            return pending==this && SystemClock.elapsedRealtime()<end && valid(app,session);
        }
    }

    static boolean enabled(Context c) {
        return Bridge.enabled(c,"photos") && Bridge.enabled(c,"drop") && Bridge.enabled(c,"sync");
    }

    private static boolean valid(Context app, Object session) {
        return session!=null && session==Link.sessionKey() && Bridge.v2 && enabled(app);
    }

    static void stateChanged(Context c) {
        Object session=Link.sessionKey();
        if (!valid(c,session) || !PhotoActivity.access(c)) requests.clear();
        else requests.expire(session,SystemClock.elapsedRealtime());
        Request r=pending;
        if (r!=null && !r.current()) finish(r,"expired");
    }

    static boolean pending() {
        Request r=pending;
        return r!=null && r.current() && r.output==null && !r.preparing;
    }

    static String action(String id) {
        return pending() && pending.id.equals(id) ? pending.action : null;
    }

    private static boolean result(String id,String reason) {
        return Link.send(Bridge.message("photoResult","id",id,"reason",reason));
    }

    static void receive(Context c,JSONObject frame) {
        if (!Bridge.v2 || !Link.connected() || frame.length()!=5 || !"photoRequest".equals(frame.opt("kind"))
                || !(frame.opt("id") instanceof String) || !(frame.opt("action") instanceof String)
                || !(frame.opt("token") instanceof String) ||
                !(frame.opt("at") instanceof Long || frame.opt("at") instanceof Integer)) return;
        String id=frame.optString("id"), action=frame.optString("action"), token=frame.optString("token");
        long elapsed=SystemClock.elapsedRealtime();
        if (!requests.accept(id,action,token,frame.optLong("at"),System.currentTimeMillis(),elapsed)) return;
        stateChanged(c);
        if (!enabled(c)) { result(id,"unavailable"); return; }
        if (pending!=null || UniversalDrop.sending()) { result(id,"busy"); return; }
        if ("download".equals(action)) {
            if (!Bridge.unlocked(c) || !PhotoActivity.access(c)) { result(id,"denied"); return; }
            Object session=Link.sessionKey();
            Picture photo=requests.take(token,session,elapsed);
            if (photo==null) { result(id,"expired"); return; }
            Source source=new Source(c.getApplicationContext(),photo,session,false);
            if (!UniversalDrop.startPhoto(c,id,source)) result(id,"unavailable");
            return;
        }
        if ("recent".equals(action)) requests.clear();
        Request r=new Request(c,id,action);
        pending=r;
        MAIN.postDelayed(r.timeout,PhotoRequests.REVIEW_MS);
        try {
            NotificationManager manager=c.getSystemService(NotificationManager.class);
            if (!manager.areNotificationsEnabled()) return;
            NotificationChannel channel=new NotificationChannel(CHANNEL,"Photo requests",NotificationManager.IMPORTANCE_DEFAULT);
            manager.createNotificationChannel(channel);
            PendingIntent click=PendingIntent.getActivity(c,NOTICE,intent(r),
                    PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_CANCEL_CURRENT);
            manager.notify(NOTICE,new Notification.Builder(c,CHANNEL).setSmallIcon(R.drawable.tile)
                    .setContentTitle("camera".equals(action) ? "Take a photo for Mac" : "Review recent photos request")
                    .setContentText("Tap to review the request from your paired Mac.")
                    .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(click)
                    .setAutoCancel(true).setTimeoutAfter(PhotoRequests.REVIEW_MS).build());
        } catch (RuntimeException ignored) { /* Main also exposes the pending request. */ }
    }

    private static Intent intent(Request r) {
        return new Intent(r.app,PhotoActivity.class).setAction("local.galaxylink.PHOTO."+r.id)
                .putExtra("id",r.id);
    }

    static void review(Activity activity) {
        if (pending()) activity.startActivity(intent(pending));
    }

    private static void hide(Request r) {
        try { r.app.getSystemService(NotificationManager.class).cancel(NOTICE); }
        catch (RuntimeException ignored) {}
    }

    private static void finish(Request r,String reason) {
        if (pending!=r) return;
        pending=null;
        MAIN.removeCallbacks(r.timeout);
        r.signal.cancel();
        hide(r);
        if (r.output!=null) PhotoOutput.release(r.app,r.output);
        if (reason!=null && r.route.current() && Bridge.v2) result(r.id,reason);
    }

    static void cancel(String id,String reason) {
        Request r=pending;
        if (r!=null && r.id.equals(id) && !r.preparing) finish(r,reason);
    }

    static void stopRequest(String id,String reason) {
        Request r=pending;
        if (r!=null && r.id.equals(id) && r.current() &&
                ("canceled".equals(reason) || "timeout".equals(reason))) finish(r,null);
    }

    static Uri capture(String id) throws IOException {
        if (!"camera".equals(action(id))) throw new IOException();
        Request r=pending;
        r.output=PhotoOutput.prepare(r.app);
        hide(r);
        return r.output;
    }

    static void captured(String id) {
        Request r=pending;
        if (r==null || !r.id.equals(id) || r.output==null || r.preparing) return;
        if (!r.current() || !Bridge.unlocked(r.app)) { finish(r,"expired"); return; }
        File file=PhotoOutput.finish(r.app,r.output);
        Uri uri=r.output;
        prepare(r,()->{
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(file.getAbsolutePath(),options);
            String ext=extension(options.outMimeType);
            long n=file.length();
            if (options.outWidth<1 || options.outHeight<1 || ext==null || n<1 || n>DropProtocol.LIMIT)
                throw new IOException();
            Picture picture=new Picture(uri,(int)n,ext,0,null);
            MAIN.post(()->{
                if (!r.current()) { finish(r,"expired"); return; }
                Source source=new Source(r.app,picture,r.session,true);
                if (!UniversalDrop.startPhoto(r.app,id,source)) { finish(r,"unavailable"); return; }
                r.output=null; // Universal Drop owns cleanup on success, timeout and cancellation.
                finish(r,null);
            });
        });
    }

    private interface Task { void execute() throws IOException, InterruptedException; }
    private static void prepare(Request r, Task task) {
        r.preparing=true;
        hide(r);
        try {
            IO.execute(()->{
                try { task.execute(); }
                catch (IOException | RuntimeException | InterruptedException e) {
                    MAIN.post(()->finish(r,"failed"));
                }
            });
        } catch (RejectedExecutionException e) { finish(r,"busy"); }
    }

    private static String extension(String type) {
        if (type==null) return null;
        switch (type) {
            case "image/jpeg": return "jpg";
            case "image/png": return "png";
            case "image/webp": return "webp";
            case "image/heic": return "heic";
            case "image/heif": return "heif";
            case "image/avif": return "avif";
            case "image/gif": return "gif";
            default: return null;
        }
    }

    private static final Uri COLLECTION=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    private static final String[] COLUMNS={_ID,SIZE,MIME_TYPE,GENERATION_MODIFIED,DATE_ADDED};

    private static final class Picture {
        final Uri uri;
        final int size;
        final String ext, version;
        final long revision;
        Picture(Uri uri,int size,String ext,long revision,String version) {
            this.uri=uri; this.size=size; this.ext=ext; this.revision=revision; this.version=version;
        }
        static Picture read(Cursor row,String version) {
            long n=row.getLong(1);
            String ext=extension(row.getString(2));
            if (ext==null || n<1 || n>DropProtocol.LIMIT || row.isNull(3)) return null;
            return new Picture(ContentUris.withAppendedId(COLLECTION,row.getLong(0)),(int)n,ext,row.getLong(3),version);
        }
        void check(Context c) throws IOException {
            // Generation numbers can repeat after a MediaStore rebuild.
            if (version==null || !version.equals(MediaStore.getVersion(c,MediaStore.VOLUME_EXTERNAL_PRIMARY)))
                throw new IOException();
            ContentResolver resolver=c.getContentResolver();
            try (Cursor cursor=resolver.query(uri,COLUMNS,IS_PENDING+"=0 AND "+IS_TRASHED+"=0",null,null)) {
                Picture p=cursor==null || !cursor.moveToFirst() ? null : read(cursor,version);
                if (p==null || !uri.equals(p.uri) || !ext.equals(p.ext) || revision!=p.revision || size!=p.size)
                    throw new IOException();
            }
        }
    }

    /** Only a verified capture or a consumed album handle can create a Source. */
    static final class Source {
        final Uri uri;
        final int size;
        final String name;
        private final Context app;
        private final Picture photo;
        private final Object session;
        private final boolean camera;
        private Source(Context app,Picture photo,Object session,boolean camera) {
            this.app=app; this.photo=photo; this.session=session; this.camera=camera;
            this.uri=photo.uri; this.size=photo.size;
            name="Galaxy-"+UUID.randomUUID().toString().substring(0,12)+"."+photo.ext;
        }
        boolean current() { return valid(app,session) && (camera || PhotoActivity.access(app)); }
        InputStream open() throws IOException {
            ContentResolver resolver=app.getContentResolver();
            if (!camera) photo.check(app);
            InputStream in=resolver.openInputStream(uri);
            if (!camera) {
                try { photo.check(app); }
                catch (IOException | RuntimeException e) { if (in!=null) in.close(); throw e; }
            }
            return in;
        }
        void release() { if (camera) PhotoOutput.release(app,uri); }
    }

    static void shareRecent(String id) {
        if (!"recent".equals(action(id))) return;
        Request r=pending;
        if (!PhotoActivity.access(r.app) || !Bridge.unlocked(r.app)) { finish(r,"denied"); return; }
        prepare(r,()->{
            Map<String,Picture> album=new HashMap<>();
            ContentResolver resolver=r.app.getContentResolver();
            String version=MediaStore.getVersion(r.app,MediaStore.VOLUME_EXTERNAL_PRIMARY);
            if (version==null) throw new IOException();
            Bundle options=new Bundle();
            options.putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS,new String[]{DATE_ADDED,_ID});
            options.putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION,ContentResolver.QUERY_SORT_DIRECTION_DESCENDING);
            options.putInt(ContentResolver.QUERY_ARG_LIMIT,PhotoRequests.LIMIT);
            options.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,IS_PENDING+"=0 AND "+IS_TRASHED+"=0 AND "+SIZE+">0");
            try (Cursor cursor=resolver.query(COLLECTION,COLUMNS,options,r.signal)) {
                if (cursor==null) throw new IOException();
                for (int i=0;i<PhotoRequests.LIMIT && cursor.moveToNext();i++) {
                    if (!r.current() || !Bridge.unlocked(r.app)) throw new IOException();
                    Picture p=Picture.read(cursor,version);
                    if (p==null) continue;
                    byte[] data;
                    try {
                        data=thumbnail(resolver,p.uri,r.route.bluetooth(),r.signal);
                        p.check(r.app);
                    } catch (IOException | RuntimeException unsupported) { continue; }
                    String token=UUID.randomUUID().toString();
                    JSONObject thumb=Bridge.message("photoThumb","id",r.id,"token",token,
                            "data",Base64.getEncoder().encodeToString(data));
                    if (!r.route.sendChunk(thumb,()->r.current() && PhotoActivity.access(r.app)
                            && Bridge.unlocked(r.app))) throw new IOException();
                    album.put(token,p);
                }
            }
            MAIN.post(()->{
                if (!r.current()) { finish(r,"expired"); return; }
                if (album.isEmpty()) { finish(r,"empty"); return; }
                if (result(r.id,"ready")) {
                    requests.publish(r.session,SystemClock.elapsedRealtime(),album);
                    MAIN.postDelayed(()->requests.expire(Link.sessionKey(),SystemClock.elapsedRealtime()),PhotoRequests.ACCESS_MS);
                }
                finish(r,null);
            });
        });
    }

    private static byte[] thumbnail(ContentResolver resolver,Uri uri,boolean ble,CancellationSignal signal)
            throws IOException {
        int edge=ble?128:320;
        Bitmap bitmap=resolver.loadThumbnail(uri,new Size(edge,edge),signal);
        try {
            double ratio=Math.min(1.0,(double)edge/Math.max(bitmap.getWidth(),bitmap.getHeight()));
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            for (int quality : new int[]{82,65,45,35}) {
                int w=Math.max(1,(int)(bitmap.getWidth()*ratio)), h=Math.max(1,(int)(bitmap.getHeight()*ratio));
                Bitmap image=Bitmap.createScaledBitmap(bitmap,w,h,true);
                try {
                    bytes.reset();
                    if (image.compress(Bitmap.CompressFormat.JPEG,quality,bytes) && bytes.size()<= (ble?4096:24576))
                        return bytes.toByteArray();
                } finally { if (image!=bitmap) image.recycle(); }
                ratio*=0.76;
            }
            throw new IOException();
        } finally { bitmap.recycle(); }
    }
}
