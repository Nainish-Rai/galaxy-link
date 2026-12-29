package local.galaxylink;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static local.galaxylink.DropProtocol.*;
import static local.galaxylink.UniversalDrop.*;

// In-memory Android stand-ins. The production transfer workers, cancellation
// paths, validation, publication sequence and session checks are unchanged.
final class Context {
    final ContentResolver store = new ContentResolver();
    Context getApplicationContext(){ return this; }
    ContentResolver getContentResolver(){ return store; }
    File getCacheDir(){ throw new AssertionError(); }
}
class Uri {}
class DropShare { static boolean granted(Context c, Uri u){ return true; } }
class ContentValues extends HashMap<String,Object> {}
class Environment { static String DIRECTORY_DOWNLOADS = "Download"; }
class MediaStore {
    static class MediaColumns {
        static String DISPLAY_NAME="name", MIME_TYPE="type", RELATIVE_PATH="path", IS_PENDING="pending";
    }
    static class Downloads { static Uri EXTERNAL_CONTENT_URI = new Uri(); }
}
class MimeTypeMap {
    static MimeTypeMap getSingleton(){ return new MimeTypeMap(); }
    String getMimeTypeFromExtension(String ext){ return "text/plain"; }
}
class ContentResolver {
    final Map<Uri,byte[]> published = new LinkedHashMap<>();
    final Map<Uri,ByteArrayOutputStream> pending = new ConcurrentHashMap<>();
    boolean failUpdate;
    Uri insert(Uri root, ContentValues values) {
        assert root == MediaStore.Downloads.EXTERNAL_CONTENT_URI && values.get("pending").equals(1);
        assert values.get("path").equals("Download/Galaxy Link") && values.get("name").equals("file.txt");
        Uri uri=new Uri();
        pending.put(uri,new ByteArrayOutputStream());
        return uri;
    }
    OutputStream openOutputStream(Uri uri,String mode) {
        assert mode.equals("w") && pending.containsKey(uri) && !published.containsKey(uri);
        return pending.get(uri);
    }
    InputStream openInputStream(Uri uri) {
        return new ByteArrayInputStream(pending.get(uri).toByteArray());
    }
    int update(Uri uri,ContentValues values,String where,String[] params){
        assert values.size()==1 && values.get("pending").equals(0);
        if (failUpdate) return 0;
        published.put(uri,pending.remove(uri).toByteArray());
        return 1;
    }
    void delete(Uri uri,String where,String[] params){
        assert !published.containsKey(uri) && pending.remove(uri)!=null;
    }
}
class Toast {
    static final int LENGTH_SHORT=1;
    static Toast makeText(Context app,String message,int length){return new Toast();}
    void show(){}
}
class Handler {
    static final Queue<Runnable> main = new ConcurrentLinkedQueue<>();
    static final Set<Runnable> timers = new HashSet<>();
    Handler(Looper l){}
    void postDelayed(Runnable r,long delay){ timers.add(r); }
    void post(Runnable r){ main.add(r); }
    void removeCallbacks(Runnable r){ timers.remove(r); }
}
class Looper { static Looper getMainLooper(){return new Looper();} }
class SystemClock { static long now; static long elapsedRealtime(){return now;} }
class Link {
    static int generation;
    static final Queue<JSONObject> frames = new ConcurrentLinkedQueue<>();
    static boolean connected(){ return true; }
    static boolean send(byte[] line){ return frames.offer(JSONObject.parse(line)); }
    static class ImageRoute {
        int captured = generation;
        boolean current(){ return captured == generation; }
        boolean bluetooth(){return false;}
        boolean sendChunk(byte[] frame,java.util.function.BooleanSupplier active) {
            return active.getAsBoolean() && send(frame);
        }
    }
}

class Bridge {
    static boolean continuity = true, handoff = true;
    static boolean enabled(Context c,String key) { return !key.equals("handoff") || handoff; }
    static boolean unlocked(Context c) { return true; }
    static String fresh() { return UUID.randomUUID().toString(); }
}

class StoreChecks {
    static final Context app = new Context();
    static String id;
    static void post(String kind,Object... args) {
        UniversalDrop.receive(app,JSONObject.message(kind,args).put("id",id).line());
    }
    static void waitFor(java.util.function.BooleanSupplier ready) throws Exception {
        long until = System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
        do {
            while(!Handler.main.isEmpty()) Handler.main.remove().run();
            if (ready.getAsBoolean()) return;
            Thread.sleep(2);
        } while(System.nanoTime()<until);
        throw new AssertionError("worker did not finish");
    }
    static JSONObject expect(String kind) throws Exception {
        waitFor(()-> !Link.frames.isEmpty());
        JSONObject frame=Link.frames.remove();
        assert kind.equals(frame.opt("kind")) && id.equals(frame.opt("id"));
        return frame;
    }
    static void begin() throws Exception {
        id=UUID.randomUUID().toString();
        post("dropStart","name","file.txt","document",true,"size",3);
        assert expect("dropAck").opt("offset").equals(0) && busy();
        assert app.store.pending.size()==1;
        post("dropChunk","offset",0,"data","YWJj");
        assert expect("dropAck").opt("done").equals(false);
    }
    static void clean() throws Exception {
        waitFor(()-> app.store.pending.isEmpty() && !busy());
        assert app.store.published.size()==2 && Handler.timers.isEmpty() && Link.frames.isEmpty();
    }
    static void test() throws Exception {
        String sha="ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        String prior = null;
        for (int i=0; i<2; i++) {
            begin();
            assert app.store.published.size()==i;
            post("dropEnd","sha256",sha);
            assert expect("dropAck").opt("done").equals(true) && app.store.published.size()==i+1;
            assert hasReceived() && receivedDocument();
            assert isLatest(id) && !isLatest(prior);
            prior = receivedID();
        }
        clean();
        post("dropStart","name","file.txt","document",true,"size",3);
        assert expect("dropCancel").opt("reason").equals("invalid");
        begin();
        post("dropEnd","sha256","wrong");
        assert expect("dropCancel").opt("reason").equals("invalid");
        clean();
        begin();
        cancel();
        assert expect("dropCancel").opt("reason").equals("canceled");
        clean();
        begin();
        SystemClock.now += IDLE_MS;
        Handler.timers.iterator().next().run();
        assert expect("dropCancel").opt("reason").equals("timeout");
        clean();
        begin();
        Link.generation++;
        stateChanged(app);
        clean();
        begin();
        app.store.failUpdate=true;
        post("dropEnd","sha256",sha);
        assert expect("dropCancel").opt("reason").equals("storage");
        clean();
        begin();
        Bridge.handoff=false;
        stateChanged(app);
        assert expect("dropCancel").opt("reason").equals("changed");
        clean();
        System.out.println("Pending storage, duplicate filenames, publication failure, cancellation, timeout and route changes passed");
    }
    public static void main(String[] args) {
        try { test(); System.exit(0); }
        catch (Throwable failure) { failure.printStackTrace(); System.exit(1); }
    }
}
