package local.galaxylink;

import android.app.Activity;
import android.widget.Toast;

/** Only opened by tapping an immutable notification or the in-app request. */
public final class HotspotActivity extends Activity {
    @Override protected void onResume() {
        super.onResume();
        if (!PhoneHotspot.open(this,getIntent().getStringExtra("id")))
            Toast.makeText(this,"Check the request in Galaxy Link or open Mobile Hotspot in Settings.",
                    Toast.LENGTH_LONG).show();
        finish();
    }
}
