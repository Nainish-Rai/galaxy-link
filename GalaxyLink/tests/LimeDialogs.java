package local.galaxylink;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Render the production Handoff review with inert controls and a synthetic URL. */
final class LimeDialogs {
    static View render(Context c) {
        Lime ui = new Lime(c);
        String origin = "https://example.invalid";
        String url = origin + "/travel/weekend-in-the-mountains?day=2&view=map";
        LinearLayout panel = ui.linkReview("Continue from Mac",origin,url,
                "Open webpage","Dismiss",v -> {},v -> {});
        // Android resolves the requested text direction on the first layout.
        panel.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(320), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        panel.layout(0,0,panel.getMeasuredWidth(),panel.getMeasuredHeight());
        checkAddress((TextView)panel.getChildAt(1),origin);
        checkAddress((TextView)panel.getChildAt(2),url);
        for (int i = 3; i < 5; i++) {
            View button = panel.getChildAt(i);
            if (!button.getFilterTouchesWhenObscured() || !button.hasOnClickListeners())
                throw new AssertionError("Handoff action lost its touch guard or listener");
        }
        FrameLayout frame = new FrameLayout(c);
        frame.setBackgroundColor(ui.dark ? ui.page : ui.control);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER);
        int gap = ui.dp(16);
        params.setMargins(gap,gap,gap,gap);
        frame.addView(ui.sheet(panel),params);
        return frame;
    }

    private static void checkAddress(TextView text, String expected) {
        if (!expected.contentEquals(text.getText()) || text.getTextDirection() != View.TEXT_DIRECTION_LTR ||
                text.getEllipsize() != null || text.getHyphenationFrequency() != android.text.Layout.HYPHENATION_FREQUENCY_NONE)
            throw new AssertionError("Handoff review must display the exact address");
    }
}
