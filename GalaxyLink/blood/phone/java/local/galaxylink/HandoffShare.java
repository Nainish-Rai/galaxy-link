package local.galaxylink;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Continue on Mac in the share menu. Choosing it is the approval, so nothing is shown.
 * Receives plain text only. No URI grants, implicit intent forwarding or clipboard reads.
 */
public final class HandoffShare extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        HandoffLink page = null;
        try {
            Intent share = getIntent();
            if (Intent.ACTION_SEND.equals(share.getAction()) && "text/plain".equals(share.getType())
                    && !share.hasExtra(Intent.EXTRA_STREAM)) {
                page = HandoffLink.shared(share.getCharSequenceExtra(Intent.EXTRA_TEXT));
            }
        } catch (RuntimeException malformed) { /* Invalid extras from another app. */ }
        if (!Handoff.enabled(this)) say("Turn on Handoff in Galaxy Link.");
        else if (!Handoff.available(this)) {
            say("Connect to your Mac, then share the page again.");
            Bridge.start(this);
            Link.retry();
        } else if (page == null) say("Share one HTTP or HTTPS link from your browser.");
        else if (state == null) Handoff.send(this,page);
        finish();
    }
    private void say(String message) { Toast.makeText(this,message,Toast.LENGTH_SHORT).show(); }
}
