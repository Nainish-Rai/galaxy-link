package local.galaxylink;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Lime layout and type with One UI actions and Apple system neutrals. */
final class Lime {
    private final Context context;
    private final float density;
    final boolean dark;
    final int page, surface, surface2, surface3, raised, line, lineStrong, control;
    final int fg, fg2, fg3, disabled;
    final int accent, onAccent, accentLine, accentActive, controlActive;
    final int success, warn, dangerText;

    Lime(Context context) {
        this.context = context;
        density = context.getResources().getDisplayMetrics().density;
        int mode = context.getResources().getConfiguration().uiMode;
        dark = (mode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        // Apple HIG unified gray scale, with black for the Galaxy OLED canvas.
        page = dark ? 0xff000000 : 0xffffffff;
        surface = dark ? 0xff1c1c1e : 0xfff2f2f7;
        surface2 = dark ? 0xff2c2c2e : 0xffe5e5ea;
        surface3 = dark ? 0xff3a3a3c : 0xffd1d1d6;
        raised = dark ? 0xff242426 : 0xffffffff;
        line = dark ? 0xff3a3a3c : 0xffe5e5ea;
        lineStrong = dark ? 0xff48484a : 0xffc7c7cc;
        control = dark ? 0xffaeaeb2 : 0xff636366;
        fg = dark ? 0xffffffff : 0xff000000;
        fg2 = dark ? 0xffd1d1d6 : 0xff48484a;
        fg3 = dark ? 0xffaeaeb2 : 0xff636366;
        disabled = dark ? 0xff8e8e93 : 0xff636366;

        // One UI Primary dark (contained buttons) and Color control activated.
        // Apple increased-contrast blue distinguishes the pressed state.
        controlActive = 0xff3e91ff;
        accent = dark ? controlActive : 0xff0072de;
        onAccent = page;
        accentLine = dark ? 0xff5cb8ff : 0xff1e6ef4;
        accentActive = accentLine;
        success = dark ? 0xff4ad968 : 0xff008932;
        warn = dark ? 0xffffa056 : 0xffc55300;
        dangerText = dark ? 0xffff6165 : 0xffe9152d;
    }

    int dp(int value) { return Math.round(value * density); }

    // Cache font faces only. A recreated screen always resolves its own color mode and density.
    private static final SparseArray<Typeface> fonts = new SparseArray<>();

    Typeface font(int weight) {
        Typeface face = fonts.get(weight);
        if (face != null) return face;
        face = new Typeface.Builder(context.getAssets(), "HankenGrotesk.ttf")
                .setFontVariationSettings("'wght' " + weight).setWeight(weight).build();
        if (face == null) return Typeface.create(Typeface.DEFAULT, weight, false);
        fonts.put(weight, face);
        return face;
    }

    GradientDrawable round(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    TextView text(String label, int sizeSp, int color, int weight) {
        TextView text = new TextView(context);
        text.setTypeface(font(weight));
        text.setTextSize(sizeSp);
        text.setTextColor(color);
        text.setIncludeFontPadding(false);
        text.setLetterSpacing(sizeSp >= 22 ? -0.01f : 0f);
        text.setLineSpacing(0, sizeSp >= 18 ? 1f : 1.12f);
        text.setText(label);
        return text;
    }

    static void message(TextView label, String value) {
        if (!value.contentEquals(label.getText())) label.setText(value);
    }

    TextView fileLabel() {
        TextView label = text("",16,fg,500);
        label.setBackground(round(surface,12));
        label.setTextDirection(View.TEXT_DIRECTION_LTR);
        int inset = dp(16);
        label.setPadding(inset,inset,inset,inset);
        return label;
    }

    Button button(String label, boolean primary, View.OnClickListener listener) {
        Button button = new Button(context);
        styleButton(button, primary);
        button.setText(label);
        button.setFilterTouchesWhenObscured(true);
        button.setOnClickListener(listener);
        return button;
    }

    void styleButton(Button button, boolean primary) {
        int fill = primary ? accent : surface2;
        int[] off = {-android.R.attr.state_enabled};
        int[] rest = {};
        GradientDrawable focused = round(fill, 999);
        focused.setStroke(dp(2), accentLine);
        StateListDrawable background = new StateListDrawable();
        background.addState(off, round(surface2, 999));
        background.addState(new int[]{android.R.attr.state_pressed}, round(primary ? accentActive : surface3, 999));
        background.addState(new int[]{android.R.attr.state_focused}, focused);
        background.addState(rest, round(fill, 999));
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setBackgroundTintList(null);
        button.setBackground(background);
        button.setAllCaps(false);
        button.setSingleLine(false);
        button.setEllipsize(null);
        button.setTypeface(font(500));
        button.setTextSize(16);
        button.setLetterSpacing(0);
        button.setTextColor(new ColorStateList(new int[][]{off, rest},
                new int[]{disabled, primary ? onAccent : fg}));
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(16), dp(8), dp(16), dp(8));
        button.setMinHeight(dp(48));
    }

    <T extends View> T append(LinearLayout panel, T child, int gapDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(gapDp);
        panel.addView(child, params);
        return child;
    }

    LinearLayout panel(String title) {
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        int inset = dp(24);
        panel.setPadding(inset, inset, inset, inset);
        if (title != null) {
            append(panel, text(title, 22, fg, 600), 0).setAccessibilityHeading(true);
            panel.setAccessibilityPaneTitle(title);
        }
        return panel;
    }

    /** Keep the exact address and its origin visible separately in either text direction. */
    LinearLayout linkReview(String title, String origin, String address, String action, String cancel,
                            View.OnClickListener confirm, View.OnClickListener dismiss) {
        LinearLayout panel = panel(title);
        TextView host = append(panel,text(origin,16,fg,500),16);
        host.setTextDirection(View.TEXT_DIRECTION_LTR);
        host.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        TextView url = append(panel,text(address,14,fg2,400),8);
        url.setTextDirection(View.TEXT_DIRECTION_LTR);
        url.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        url.setBackground(round(surface,12));
        int inset = dp(16);
        url.setPadding(inset,inset,inset,inset);
        append(panel,button(action,true,confirm),24);
        append(panel,button(cancel,false,dismiss),8);
        return panel;
    }

    /** Allow files, full URLs, and scaled labels to grow without clipping the controls. */
    ScrollView sheet(LinearLayout panel) {
        ScrollView scroll = new ScrollView(context);
        scroll.setClipToOutline(true);
        scroll.setBackground(round(raised, 24));
        scroll.addView(panel);
        return scroll;
    }

    void show(Window window, LinearLayout panel) {
        window.requestFeature(Window.FEATURE_NO_TITLE);
        window.setBackgroundDrawable(round(raised, 24));
        window.setDimAmount(dark ? .64f : .5f);
        window.setContentView(sheet(panel));
        int width = context.getSystemService(WindowManager.class).getCurrentWindowMetrics().getBounds().width();
        window.setLayout(Math.min(dp(384), width - dp(32)), WindowManager.LayoutParams.WRAP_CONTENT);
    }
}
