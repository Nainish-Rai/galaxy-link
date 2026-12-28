package local.galaxylink;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

/** Only the local Review button and an immutable notification intent can start this activity. */
public final class HandoffPage extends HandoffDialog {
    private String id;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        id = getIntent().getStringExtra("id");
        HandoffLink page = Handoff.page(this,id);
        // The tap on the notification is the answer when pages open automatically.
        if (page != null && Handoff.automatic(this) && Bridge.unlocked(this)) { confirm(page); return; }
        showPage(page, "Continue from Mac", "Open webpage", "Dismiss",
                "This webpage expired. Send it again from your Mac.");
    }

    @Override void confirm(HandoffLink shown) {
        HandoffLink now = Handoff.page(this,id);
        if (now == null || !now.url.equals(shown.url)) {
            Toast.makeText(this,"This webpage expired.",Toast.LENGTH_SHORT).show();
        } else {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(shown.url))
                        .addCategory(Intent.CATEGORY_BROWSABLE));
                Handoff.dismiss(this,id);
            } catch (RuntimeException unavailable) {
                Toast.makeText(this,"Couldn’t open this webpage.",Toast.LENGTH_SHORT).show();
            }
        }
        finish();
    }

    @Override void dismiss() { Handoff.dismiss(this,id); finish(); }
}

/** Always show the complete address and a separate origin before enabling an action. */
abstract class HandoffDialog extends Activity {
    abstract void confirm(HandoffLink shown);
    void dismiss() { finish(); }

    final void showPage(HandoffLink page, String title, String action, String cancel, String error) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        Lime ui = new Lime(this);
        LinearLayout panel;
        if (page == null) {
            panel = ui.panel(title);
            ui.append(panel,ui.text(error,16,ui.dangerText,500),16);
            ui.append(panel,ui.button("Close",false,v -> dismiss()),24);
        } else {
            panel = ui.linkReview(title,page.origin,page.url,action,cancel,v -> {
                if (!hasWindowFocus() || !Bridge.unlocked(this)) return;
                v.setEnabled(false);
                confirm(page);
            },v -> dismiss());
        }
        ui.show(getWindow(),panel);
    }
}
