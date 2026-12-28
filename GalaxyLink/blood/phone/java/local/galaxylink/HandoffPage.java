package local.galaxylink;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Toast;

/** What the notification opens: the page itself. Only an immutable notification intent can start this. */
public final class HandoffPage extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String id = getIntent().getStringExtra("id");
        HandoffLink page = Handoff.page(this,id);
        if (page == null) say("This webpage expired. Send it again from your Mac.");
        else if (Handoff.view(this,page)) Handoff.dismiss(this,id);
        else say("Couldn’t open this webpage.");
        finish();
    }
    private void say(String message) { Toast.makeText(this,message,Toast.LENGTH_SHORT).show(); }
}
