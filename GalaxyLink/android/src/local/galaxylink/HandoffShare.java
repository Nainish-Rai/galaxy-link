package local.galaxylink;

import android.content.Intent;
import android.os.Bundle;

/** Receive plain text only. No URI grants, implicit intent forwarding or clipboard reads. */
public final class HandoffShare extends HandoffDialog {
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
        String error = "Share one HTTP or HTTPS link from your browser.";
        if (!Handoff.enabled(this)) {
            error = "Turn on Handoff in Galaxy Link.";
            page = null;
        } else if (!Handoff.available(this)) {
            error = "Connect both updated Galaxy Link helpers, then share the page again.";
            page = null;
            Bridge.start(this);
            Link.retry();
        }
        showPage(page,"Continue on Mac","Send webpage","Cancel",error);
    }
    @Override void confirm(HandoffLink shown) {
        Handoff.send(this,shown);
        finish();
    }
}
