package local.galaxylink;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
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
        showPage(Handoff.page(this,id), "Continue from Mac", "Open", "Dismiss",
                "This webpage expired. Send it again from your Mac.");
    }

    @Override void confirm(HandoffLink shown) {
        if (Handoff.page(this,id) != shown) {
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
    private int dp(int n) { return Math.round(getResources().getDisplayMetrics().density * n); }
    abstract void confirm(HandoffLink shown);
    void dismiss() { finish(); }

    final void showPage(HandoffLink page, String title, String action, String cancel, String error) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20),dp(18),dp(20),dp(12));
        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextSize(21);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        panel.addView(heading);
        TextView origin = new TextView(this);
        origin.setText(page == null ? error : page.origin);
        origin.setTextDirection(View.TEXT_DIRECTION_LTR);
        origin.setTextSize(16);
        origin.setPadding(0,dp(14),0,dp(10));
        panel.addView(origin);
        if (page != null) {
            TextView url = new TextView(this);
            url.setText(page.url);
            url.setTextSize(14);
            url.setTextDirection(View.TEXT_DIRECTION_LTR);
            url.setPadding(0,0,0,dp(10));
            panel.addView(url);
        }
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        Button close = new Button(this);
        close.setText(page == null ? "OK" : cancel);
        close.setOnClickListener(v -> dismiss());
        actions.addView(close);
        if (page != null) {
            Button submit = new Button(this);
            submit.setText(action);
            submit.setFilterTouchesWhenObscured(true);
            submit.setOnClickListener(v -> {
                if (!hasWindowFocus() || !Bridge.unlocked(this)) return;
                submit.setEnabled(false);
                confirm(page);
            });
            actions.addView(submit);
        }
        panel.addView(actions,-1,-2);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        setContentView(scroll);
        getWindow().setLayout(Math.min(dp(400),(int)(getResources().getDisplayMetrics().widthPixels*0.92)),-2);
    }
}
