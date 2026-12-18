package local.galaxylink;
import android.service.quicksettings.TileService;
import android.content.Intent;
import android.app.PendingIntent;
import android.os.Build;
public final class SendTile extends TileService {
    public void onClick() {
        Intent i=new Intent(this,Send.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT>=34) startActivityAndCollapse(PendingIntent.getActivity(this,0,i,PendingIntent.FLAG_IMMUTABLE));
        else startActivityAndCollapse(i);
    }
}
