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
import static android.provider.MediaStore.MediaColumns.*;

/** Reviews, captures and the media store. `photos.blood` decides which requests and handles are
 * valid. Request lifetimes live on the main thread. One bounded worker prepares thumbnails.
 * No URI, media ID or path is sent to the Mac. */
final class PhonePhotos {
    private static final int NOTICE=7251;
    private static final String CHANNEL="galaxylink.photos";
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final ExecutorService IO=new ThreadPoolExecutor(0,1,15,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1),r->new Thread(r,"GalaxyLink-Photos"));
    private static final int LIMIT=12;
    private static final long REVIEW_MS=180_000L, ACCESS_MS=300_000L;
    /** What each published handle stands for. Blood says which handles still work. */
    private static final Map<String,Picture> album=new HashMap<>();
    private static volatile Request pending;

    private static final class Request {
        final Context app;
        final String id, action;
        final long session=Link.session();
        final Link.ImageRoute route=new Link.ImageRoute();
        final long end=SystemClock.elapsedRealtime()+REVIEW_MS;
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

    private static boolean valid(Context app, long session) {
        return session!=0 && session==Link.session() && Bridge.v2 && enabled(app);
    }

    static void stateChanged(Context c) {
        long session=Link.session();
        if (!valid(c,session) || !PhotoActivity.access(c)) forget();
        else expire(session);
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

    static boolean result(String id,String reason) {
        return Link.send(Core.call(CoreShare.PHOTO_RESULT,id,reason).bytes());
    }

    private static void forget() { Core.call(CoreShare.ALBUM_CLEAR); album.clear(); }
    private static void expire(long session) {
        if (Core.call(CoreShare.ALBUM_EXPIRE,session,SystemClock.elapsedRealtime()).number()==0) album.clear();
    }

    static void receive(Context c,byte[] line) {
        if (!Bridge.v2 || !Link.connected()) return;
        stateChanged(c);
        long session=Link.session();
        Core.Reply reply=Core.call(CoreShare.PHOTO,session,enabled(c),pending!=null || UniversalDrop.sending(),
                Bridge.unlocked(c),PhotoActivity.access(c),System.currentTimeMillis(),SystemClock.elapsedRealtime(),line);
        int outcome=(int)reply.number();
        if (outcome==1) { Link.send(reply.bytes()); return; }
        if (outcome!=2 && outcome!=3) return;
        String id=reply.text(), action=reply.text();
        if (outcome==3) {
            Picture photo=album.remove(action);
            if (photo==null) { result(id,"expired"); return; }
            Source source=new Source(c.getApplicationContext(),photo,session,false);
            if (!UniversalDrop.startPhoto(c,id,source)) result(id,"unavailable");
            return;
        }
        if ("recent".equals(action)) album.clear();
        Request r=new Request(c,id,action);
        pending=r;
        MAIN.postDelayed(r.timeout,REVIEW_MS);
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
                    .setAutoCancel(true).setTimeoutAfter(REVIEW_MS).build());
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
        String ext=type==null ? "" : Core.call(CoreShare.PHOTO_TYPE,type).text();
        return ext.isEmpty() ? null : ext;
    }

    private static void publish(long session,Map<String,Picture> choices) {
        ArrayList<Object> args=new ArrayList<>();
        args.add(session); args.add(SystemClock.elapsedRealtime()); args.add(choices.size());
        args.addAll(choices.keySet());
        Core.call(CoreShare.ALBUM,args.toArray());
        album.clear();
        album.putAll(choices);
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
        private final long session;
        private final boolean camera;
        private Source(Context app,Picture photo,long session,boolean camera) {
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
            Map<String,Picture> choices=new HashMap<>();
            ContentResolver resolver=r.app.getContentResolver();
            String version=MediaStore.getVersion(r.app,MediaStore.VOLUME_EXTERNAL_PRIMARY);
            if (version==null) throw new IOException();
            Bundle options=new Bundle();
            options.putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS,new String[]{DATE_ADDED,_ID});
            options.putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION,ContentResolver.QUERY_SORT_DIRECTION_DESCENDING);
            options.putInt(ContentResolver.QUERY_ARG_LIMIT,LIMIT);
            options.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,IS_PENDING+"=0 AND "+IS_TRASHED+"=0 AND "+SIZE+">0");
            try (Cursor cursor=resolver.query(COLLECTION,COLUMNS,options,r.signal)) {
                if (cursor==null) throw new IOException();
                for (int i=0;i<LIMIT && cursor.moveToNext();i++) {
                    if (!r.current() || !Bridge.unlocked(r.app)) throw new IOException();
                    Picture p=Picture.read(cursor,version);
                    if (p==null) continue;
                    byte[] data;
                    try {
                        data=thumbnail(resolver,p.uri,r.route.bluetooth(),r.signal);
                        p.check(r.app);
                    } catch (IOException | RuntimeException unsupported) { continue; }
                    String token=UUID.randomUUID().toString();
                    byte[] thumb=Core.call(CoreShare.PHOTO_THUMB,r.id,token,data).bytes();
                    if (!r.route.sendChunk(thumb,()->r.current() && PhotoActivity.access(r.app)
                            && Bridge.unlocked(r.app))) throw new IOException();
                    choices.put(token,p);
                }
            }
            MAIN.post(()->{
                if (!r.current()) { finish(r,"expired"); return; }
                if (choices.isEmpty()) { finish(r,"empty"); return; }
                if (result(r.id,"ready")) {
                    publish(r.session,choices);
                    MAIN.postDelayed(()->expire(Link.session()),ACCESS_MS);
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
