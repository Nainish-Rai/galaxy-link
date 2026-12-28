package local.galaxylink;

import android.app.Activity;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.widget.Toast;
import java.util.*;

/**
 * Hands files to the phone's own Quick Share, which can reach a Mac's AirDrop. It opens with the
 * files loaded, and the user picks the Mac there. The files never pass through Galaxy Link.
 */
final class QuickShare {
    private static final String SAMSUNG = "com.samsung.android.app.sharelive", GOOGLE = "com.google.android.gms";

    static Intent picker() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    /** The files a picker returned. */
    static ArrayList<Uri> picked(Intent data) {
        ArrayList<Uri> files = new ArrayList<>();
        ClipData clip = data == null ? null : data.getClipData();
        if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) files.add(clip.getItemAt(i).getUri());
        else if (data != null && data.getData() != null) files.add(data.getData());
        return files;
    }

    static boolean send(Activity activity, ArrayList<Uri> files) {
        try {
            if (files.isEmpty()) return false;
            for (Uri file : files) if (!DropShare.granted(activity,file)) return false;
            Intent share = intent(activity,files);
            ComponentName app = app(activity,share);
            if (app != null) {
                try {
                    activity.startActivity(new Intent(share).setComponent(app));
                    return true;
                } catch (ActivityNotFoundException | SecurityException closed) { /* The share menu lists it too. */ }
            }
            activity.startActivity(Intent.createChooser(share,"Choose Quick Share"));
            return true;
        } catch (RuntimeException unavailable) { return false; }
    }

    static void sendOrSay(Activity activity, ArrayList<Uri> files) {
        if (!send(activity,files))
            Toast.makeText(activity,"Couldn’t open Quick Share. Share the file from My Files.",Toast.LENGTH_LONG).show();
    }

    private static Intent intent(Context c, ArrayList<Uri> files) {
        // Quick Share can only read what the clip grants.
        ClipData clip = ClipData.newRawUri(null,files.get(0));
        for (int i = 1; i < files.size(); i++) clip.addItem(new ClipData.Item(files.get(i)));
        String type = files.size() == 1 ? c.getContentResolver().getType(files.get(0)) : null;
        Intent share = new Intent(files.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE)
                .setType(type == null ? "*/*" : type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (files.size() == 1) share.putExtra(Intent.EXTRA_STREAM,files.get(0));
        else share.putParcelableArrayListExtra(Intent.EXTRA_STREAM,files);
        share.setClipData(clip);
        return share;
    }

    /** Samsung's Quick Share, else Google's. Google Play services also has unrelated share targets. */
    @SuppressWarnings("deprecation")
    private static ComponentName app(Context c, Intent share) {
        for (String name : new String[]{SAMSUNG,GOOGLE}) {
            for (ResolveInfo found : c.getPackageManager().queryIntentActivities(
                    new Intent(share).setPackage(name),PackageManager.MATCH_DEFAULT_ONLY)) {
                ActivityInfo a = found.activityInfo;
                if (a.exported && (SAMSUNG.equals(name) || a.name.contains("nearby.sharing")))
                    return new ComponentName(a.packageName,a.name);
            }
        }
        return null;
    }
}
