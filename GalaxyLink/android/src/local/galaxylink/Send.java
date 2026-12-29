package local.galaxylink;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public final class Send extends Activity {
    boolean sent;
    TextView message;
    public void onCreate(Bundle b) {
        super.onCreate(b);
        // Recreating the confirmation window must never replay a clipboard action.
        if (b != null) { sent=true; finish(); return; }
        if (!getIntent().getBooleanExtra("auto", false) && !Link.connected() && Bridge.enabled(this,"sync")) {
            Bridge.start(this);
            Link.retry();
        }
        Lime ui = new Lime(this);
        android.widget.LinearLayout panel = ui.panel(null);
        message = ui.append(panel,ui.text(getString(R.string.shortcut_copy),16,ui.fg,500),0);
        message.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.show(getWindow(),panel);
        message.postDelayed(this::finish,1800);
    }
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus || sent || isFinishing()) return;
        sent=true;
        attempt(0);
    }
    private void attempt(int retry) {
        if (!hasWindowFocus() || isFinishing() || isDestroyed()) return;
        boolean automatic=getIntent().getBooleanExtra("auto",false);
        String status=Bridge.sendClipboard(this,automatic,getIntent().getBooleanExtra("image",false),
                getIntent().getLongExtra("since",0));
        // Browsers may finish creating the image URI after the Copy image click.
        if (automatic && Bridge.WAITING.equals(status) && retry<3) {
            message.postDelayed(()->attempt(retry+1),270);
            return;
        }
        if (Bridge.WAITING.equals(status)) status="No new copy. Try the Copy to Mac tile.";
        message.setText(status);
        Bridge.result=status;
        message.postDelayed(this::finish,automatic?270:750);
    }
}
