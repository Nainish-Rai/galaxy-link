package local.galaxylink;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.UUID;

/**
 * Temporary full-resolution capture destination. The non-exported provider
 * honors only the exact URI granted to the system camera for this capture.
 * It never translates caller-supplied path components into file paths.
 */
public final class PhotoOutput extends ContentProvider {
    private static final String DIRECTORY="galaxy-link-capture";
    private static File file;
    private static Uri current;
    private static boolean writing;

    @Override public boolean onCreate() {
        // Clean only our own temporary captures left after process death.
        File[] files = new File(getContext().getCacheDir(), DIRECTORY).listFiles();
        if (files != null) for (File f : files)
            if (f.getName().matches("gl-[0-9]+\\.jpg")) f.delete();
        return true;
    }

    static synchronized Uri prepare(Context c) throws IOException {
        if (current!=null) throw new IOException();
        File dir=new File(c.getCacheDir(),DIRECTORY);
        if (!dir.isDirectory() && !dir.mkdir()) throw new IOException();
        file=File.createTempFile("gl-", ".jpg",dir);
        current=Uri.parse("content://local.galaxylink.photo/"+UUID.randomUUID()+".jpg");
        writing=true;
        return current;
    }

    static synchronized File finish(Context c, Uri uri) {
        if (uri==null || !uri.equals(current)) return null;
        writing=false;
        try { c.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); }
        catch (RuntimeException ignored) {}
        return file;
    }

    static synchronized void release(Context c, Uri uri) {
        File f=finish(c,uri);
        if (f!=null) {
            current=null;
            file=null;
            f.delete();
        }
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        synchronized (PhotoOutput.class) {
            if (!uri.equals(current) || (!writing && !"r".equals(mode))) throw new FileNotFoundException();
            return ParcelFileDescriptor.open(file,ParcelFileDescriptor.parseMode(mode));
        }
    }
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String sort) {
        synchronized (PhotoOutput.class) {
            if (!uri.equals(current)) return null;
            if (projection==null) projection=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
            MatrixCursor result=new MatrixCursor(projection,1);
            MatrixCursor.RowBuilder row=result.newRow();
            for(String col:projection) {
                if (OpenableColumns.DISPLAY_NAME.equals(col)) row.add("Galaxy.jpg");
                else if (OpenableColumns.SIZE.equals(col)) row.add(file.length());
                else row.add(null);
            }
            return result;
        }
    }
    @Override public String getType(Uri uri) { return "image/jpeg"; }
    @Override public Uri insert(Uri uri,ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri,ContentValues values,String where,String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri,String where,String[] args) { throw new UnsupportedOperationException(); }
}
