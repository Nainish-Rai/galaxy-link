package local.galaxylink;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.*;
import android.os.Build;
import android.view.*;
import android.widget.*;
import java.util.*;

import static local.galaxylink.HomeGlyph.Kind.*;

/**
 * Builds the native views and applies what `home.blood` says about them. The activity supplies live
 * state and owns every privileged action.
 */
final class GalaxyHome extends LinearLayout {
    enum Action {
        RETRY, FILE, NEARBY, DOCUMENT, PHOTO, CLIPBOARD, CANCEL, RECEIVED, STOP, CAMERA, WEBCAM,
        HOTSPOT, LOCK, OVERLAY, POLICY, BLUETOOTH, REQUEST_NOTICES, LISTENER, COPY_DETECTION, TEST, PAIR, PAIR_MAC
    }

    interface Actions {
        boolean enabled(String key);
        void changed(String key, boolean on);
        void perform(Action action, String id);
        void navigating(boolean settings);
    }

    static final class State {
        String route="", offline="", radio="", cellular="", transfer="", result="";
        String receivedID;
        /** 0 hidden, 1 not paired, 2 pairing, 3 paired. */
        int bond;
        int received, delivered;
        boolean nearby, continuity, ringing, busy, document, photo, webcam, hotspot, lockable, canOpen=true, seesCodes, policy=true, paired=true;
        boolean listening, detecting, missingBluetooth, missingNotices;
    }

    private final Lime ui;
    private final Actions actions;
    private final ScrollView scroll;
    private final LinearLayout home, preferences, inbox;
    private final TextView heading, status;
    private final View settings, back;
    private final Item received;
    private final Button primary;
    /** Views `home.blood` changes, by its names for them. */
    private final HashMap<String,View> views=new HashMap<>();
    private byte[] drawn={};
    private int previousY, press, tone=-1;
    private String primaryTitle="";

    GalaxyHome(Context context, Actions actions) {
        super(context);
        this.actions=actions;
        ui=new Lime(context);
        setOrientation(VERTICAL);
        setBackgroundColor(ui.page);
        setGravity(Gravity.CENTER_HORIZONTAL);
        // Keep controls within thumb reach in landscape and in large One UI windows.
        int width=dp(Math.min(672,context.getResources().getConfiguration().screenWidthDp));
        LinearLayout toolbar=horizontal();
        toolbar.setPadding(dp(16),dp(4),dp(16),dp(4));
        toolbar.setMinimumHeight(dp(56));
        addView(toolbar,new LayoutParams(width,-2));
        back=tool(BACK,"Back",v->showSettings(false,null));
        toolbar.addView(back);
        heading=ui.text("Galaxy Link",22,ui.fg,600);
        heading.setCompoundDrawablePadding(dp(8));
        heading.setAccessibilityHeading(true);
        toolbar.addView(heading,new LayoutParams(0,-2,1));
        settings=tool(GEAR,"Settings",v->showSettings(true,null));
        toolbar.addView(settings);

        View stop=keep("STOP",actionButton("Stop ringing",Action.STOP));
        stop.setVisibility(GONE);
        LayoutParams stopParams=new LayoutParams(width-dp(32),-2);
        stopParams.setMargins(0,dp(4),0,dp(8));
        addView(stop,stopParams);

        scroll=new ScrollView(context);
        addView(scroll,new LayoutParams(width,0,1));
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content=column();
        content.setPadding(dp(16),0,dp(16),dp(32));
        scroll.addView(content,-1,-2);
        View rule=new View(context);
        rule.setBackgroundColor(ui.line);
        rule.setVisibility(INVISIBLE);
        addView(rule,indexOfChild(scroll),new LayoutParams(width,1));
        scroll.setOnScrollChangeListener((v,x,y,oldX,oldY)->rule.setVisibility(y>0?VISIBLE:INVISIBLE));

        inbox=keep("inbox",ui.append(content,column(),8));
        request(CAMERA,"Review photo request",Action.CAMERA);
        request(CAMERA,"Review webcam request",Action.WEBCAM);
        request(HOTSPOT,"Open Mobile Hotspot settings",Action.HOTSPOT);
        TextView transfer=keep("transfer",ui.append(inbox,ui.text("",14,ui.fg2,400),8));
        transfer.setFontFeatureSettings("tnum");
        keep("CANCEL",ui.append(inbox,actionButton("Cancel transfers",Action.CANCEL),8));
        received=request(FILE,"View received file",Action.RECEIVED);
        inbox.setVisibility(GONE);

        home=ui.append(content,column(),12);
        LinearLayout card=ui.append(home,column(),0);
        card.setPadding(dp(20),dp(20),dp(20),dp(20));
        card.setBackground(ui.round(ui.surface,24));
        LinearLayout device=ui.append(card,horizontal(),0);
        LinearLayout summary=column();
        device.addView(summary,new LayoutParams(0,-2,1));
        status=ui.append(summary,ui.text("",14,ui.fg2,500),0);
        status.setCompoundDrawablePadding(dp(8));
        status.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.append(summary,ui.text("Mac",36,ui.fg,600),4);
        keep("route",ui.append(summary,ui.text("",14,ui.fg2,400),4));
        Configuration config=context.getResources().getConfiguration();
        if (config.screenWidthDp>=320 && config.fontScale<1.5f) {
            int size=config.screenWidthDp<360 || config.fontScale>1.15f ? 88 : 112;
            device.addView(icon(MAC,ui.fg,size),new LayoutParams(dp(size),dp(88)));
        }
        primary=ui.append(card,ui.button("Send a file",true,v->mainAction()),20);
        primary.setCompoundDrawablePadding(dp(8));
        TextView feedback=keep("feedback",ui.append(home,ui.text("",14,ui.fg2,400),8));
        feedback.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        section(home,"Quick actions");
        row(home,FILE,"Send with Quick Share","Fast for large files nearby",NEXT,v->perform(Action.NEARBY));
        keep("CLIPBOARD",row(home,CLIPBOARD,"Send clipboard","Text or an image",SEND,v->perform(Action.CLIPBOARD)));
        keep("PHOTO",row(home,PHOTO,"Send a photo","Paste on your Mac",NEXT,v->perform(Action.PHOTO)));
        keep("DOCUMENT",row(home,DOCUMENT,"Continue a document","Send a copy with Handoff",NEXT,v->perform(Action.DOCUMENT)));
        keep("LOCK",row(home,LOCK,"Lock Mac","Lock the screen now",NEXT,v->perform(Action.LOCK)));
        section(home,"Sync");
        keep("clipState",summaryRow(home,CLIPBOARD,"Clipboard",v->openSettings("clipboard")));
        keep("alertState",summaryRow(home,BELL,"Notifications",v->openSettings("notifications")));
        keep("hint",ui.append(home,ui.text("Allow notification access in Settings to keep Galaxy Link connected in the background.",14,ui.fg2,400),8));

        preferences=ui.append(content,column(),0);
        // Bind each switch only after restoring its value. Rendering never performs an action.
        Core.Reply rows=Core.call(CoreShare.SETTINGS,Build.VERSION.SDK_INT);
        for (long n=rows.number();n>0;n--) {
            int kind=(int)rows.number();
            String key=rows.text(), text=rows.text();
            View view=kind==0?section(preferences,text):kind==1?option(key,text):
                    kind==2?note(text):settingAction(text,Action.valueOf(key));
            if (!key.isEmpty()) keep(key,view);
            if ("detail".equals(key)) ((TextView)view).setFontFeatureSettings("tnum");
        }
        setPage(false);
    }

    private int dp(int n) { return ui.dp(n); }
    private LinearLayout column() {
        LinearLayout view=new LinearLayout(getContext());
        view.setOrientation(VERTICAL);
        return view;
    }
    private LinearLayout horizontal() {
        LinearLayout view=new LinearLayout(getContext());
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private ImageView icon(HomeGlyph.Kind kind,int color,int size) {
        ImageView image=new ImageView(getContext());
        image.setImageDrawable(new HomeGlyph(kind,color,dp(size)));
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    private Drawable states(int color,int radius) {
        StateListDrawable drawable=new StateListDrawable();
        GradientDrawable focus=ui.round(color,radius);
        focus.setStroke(dp(2),ui.accentLine);
        drawable.addState(new int[]{android.R.attr.state_pressed},ui.round(ui.surface3,radius));
        drawable.addState(new int[]{android.R.attr.state_focused},focus);
        drawable.addState(new int[]{android.R.attr.state_hovered},ui.round(ui.surface2,radius));
        drawable.addState(new int[0],ui.round(color,radius));
        return drawable;
    }

    private View tool(HomeGlyph.Kind kind,String name,OnClickListener listener) {
        ImageButton image=new ImageButton(getContext());
        image.setLayoutParams(new LayoutParams(dp(48),dp(48)));
        image.setImageDrawable(new HomeGlyph(kind,ui.fg,dp(20)));
        image.setContentDescription(name);
        image.setTooltipText(name);
        image.setPadding(0,0,0,0);
        image.setScaleType(ImageView.ScaleType.CENTER);
        image.setBackground(new InsetDrawable(states(ui.surface,999),dp(4)));
        image.setOnClickListener(listener);
        return image;
    }

    private TextView section(LinearLayout parent,String label) {
        TextView title=ui.append(parent,ui.text(label,18,ui.fg,600),parent.getChildCount()==0?16:32);
        title.setAccessibilityHeading(true);
        return title;
    }

    private TextView note(String message) {
        return ui.append(preferences,ui.text(message,14,ui.fg2,400),4);
    }

    private Button actionButton(String label,Action action) {
        return ui.button(label,false,v->perform(action));
    }

    private Button settingAction(String label,Action action) {
        return ui.append(preferences,actionButton(label,action),12);
    }

    private final class Item extends LinearLayout {
        TextView title;
        Item() {
            super(GalaxyHome.this.getContext());
            setGravity(Gravity.CENTER_VERTICAL);
        }

        @Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }
    }

    private Item row(LinearLayout parent, HomeGlyph.Kind glyph, String title, String hint,
                             HomeGlyph.Kind trailing, OnClickListener listener) {
        Item row=ui.append(parent,new Item(),4);
        row.setMinimumHeight(dp(56));
        row.setBackground(states(Color.TRANSPARENT,10));
        row.setPadding(0,dp(12),0,dp(12));
        row.setOnClickListener(listener);
        row.setFocusable(true);
        row.setFilterTouchesWhenObscured(true);
        row.addView(icon(glyph,ui.fg,20),new LayoutParams(dp(20),dp(20)));
        LinearLayout words=column();
        LayoutParams p=new LayoutParams(0,-2,1);
        p.setMargins(dp(16),0,dp(12),0);
        row.addView(words,p);
        row.title=ui.append(words,ui.text(title,16,ui.fg,500),0);
        if (hint!=null) ui.append(words,ui.text(hint,14,ui.fg2,400),4);
        row.addView(icon(trailing,ui.fg3,16),new LayoutParams(dp(16),dp(16)));
        return row;
    }

    private TextView summaryRow(LinearLayout page,HomeGlyph.Kind glyph,String label,OnClickListener listener) {
        LinearLayout row=row(page,glyph,label,null,NEXT,listener);
        TextView state=ui.text("",14,ui.fg2,400);
        LayoutParams p=new LayoutParams(-2,-2);
        p.setMarginEnd(dp(8));
        row.addView(state,2,p);
        return state;
    }

    private Item request(HomeGlyph.Kind glyph,String title,Action action) {
        Item row=row(inbox,glyph,title,null,NEXT,v->actions.perform(action,(String)v.getTag()));
        keep(action.name(),row);
        row.setBackground(states(ui.surface,16));
        row.setPadding(dp(16),dp(12),dp(16),dp(12));
        return row;
    }

    private Switch option(String key,String name) {
        Switch toggle=ui.append(preferences,new Switch(getContext()),8);
        toggle.setText(name);
        toggle.setTypeface(ui.font(500));
        toggle.setTextSize(16);
        toggle.setTextColor(ui.fg);
        toggle.setMinHeight(dp(48));
        toggle.setSwitchPadding(dp(12));
        toggle.setShowText(false);
        toggle.setBackground(states(Color.TRANSPARENT,10));
        toggle.setFilterTouchesWhenObscured(true);
        toggle.setButtonDrawable((Drawable)null);
        toggle.setSplitTrack(false);
        toggle.setSwitchMinWidth(dp(44));
        GradientDrawable thumb=ui.round(Color.WHITE,999);
        thumb.setSize(dp(20),dp(20));
        thumb.setStroke(1,ui.lineStrong);
        toggle.setThumbTintList(null);
        toggle.setThumbDrawable(new InsetDrawable(thumb,dp(2)));
        StateListDrawable tracks=new StateListDrawable();
        tracks.addState(new int[]{android.R.attr.state_checked},track(ui.controlActive,ui.accent));
        tracks.addState(new int[0],track(ui.surface3,ui.control));
        toggle.setTrackTintList(null);
        toggle.setTrackDrawable(tracks);
        toggle.setChecked(actions.enabled(key));
        toggle.setOnCheckedChangeListener((v,on)->actions.changed(key,on));
        return toggle;
    }

    private Drawable track(int color,int outline) {
        GradientDrawable track=ui.round(color,999);
        track.setSize(dp(44),dp(24));
        track.setStroke(dp(1),outline);
        return track;
    }

    private void openSettings(String section) { showSettings(true,views.get(section)); }

    boolean inSettings() { return preferences.getVisibility()==VISIBLE; }

    private void setPage(boolean editing) {
        visible(home,!editing);
        visible(preferences,editing);
        visible(settings,!editing);
        visible(back,editing);
        heading.setText(editing?"Settings":"Galaxy Link");
        heading.setCompoundDrawablesRelative(editing?null:new HomeGlyph(LINK,ui.fg,dp(24)),null,null,null);
        heading.setPadding(editing?dp(8):0,0,0,0);
    }

    void showSettings(boolean editing,View anchor) {
        if (!inSettings()) previousY=scroll.getScrollY();
        setPage(editing);
        actions.navigating(editing);
        setAccessibilityPaneTitle(heading.getText());
        scrollAfterLayout(editing?0:previousY,anchor);
    }

    private void scrollAfterLayout(int y,View anchor) {
        // Settings has no measured positions until its first visible layout.
        scroll.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                scroll.getViewTreeObserver().removeOnPreDrawListener(this);
                int top=anchor==null?y:anchor.getTop()+preferences.getTop()-dp(16);
                scroll.scrollTo(0,Math.max(0,top));
                return true;
            }
        });
    }

    void closeSettings() { showSettings(false,null); }
    void restore(boolean editing,int y) {
        setPage(editing);
        actions.navigating(editing);
        scrollAfterLayout(y,null);
    }
    int position() { return scroll.getScrollY(); }

    private void perform(Action action) { actions.perform(action,null); }

    private void mainAction() {
        switch (press) {
            case 1: ((Switch)views.get("sync")).setChecked(true); break;
            case 2: perform(Action.RETRY); break;
            case 3: openSettings("sharing"); break;
            case 4: perform(Action.FILE); break;
            case 5: perform(Action.PAIR_MAC); break;
        }
    }
    private <T extends View> T keep(String key,T view) { views.put(key,view); return view; }

    private static void label(TextView view,String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    private static void visible(View view,boolean show) {
        int state=show?VISIBLE:GONE;
        if (view.getVisibility()!=state) view.setVisibility(state);
    }

    private static void enabled(View view,boolean on) {
        if (view.isEnabled()==on) return;
        view.setEnabled(on);
        view.setAlpha(on?1f:.5f);
    }

    private void displayPrimary(String next,boolean enabled,boolean file) {
        if (next.equals(primaryTitle) && enabled==primary.isEnabled()) return;
        primaryTitle=next;
        primary.setEnabled(enabled);
        if (file) {
            android.text.SpannableString label=new android.text.SpannableString(next+"  \ufffc");
            android.text.style.ImageSpan arrow=new android.text.style.ImageSpan(
                    new HomeGlyph(SEND,enabled?ui.onAccent:ui.disabled,dp(16)),
                    android.text.style.ImageSpan.ALIGN_CENTER);
            label.setSpan(arrow,label.length()-1,label.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            primary.setText(label);
        } else primary.setText(next);
        primary.setContentDescription(next);
    }

    private void displayStatus(String badge,int next) {
        if (next==tone) return;
        tone=next;
        status.setText(badge);
        status.setCompoundDrawablesRelative(new HomeGlyph(DOT,
                next==1?ui.success:next==2?ui.warn:ui.fg3,dp(8)),null,null,null);
    }

    /** The argument order is `read_home` in `ops_share.blood`. */
    void render(State s) {
        received.setTag(s.receivedID);
        Core.Reply r=Core.call(CoreShare.HOME,s.route,s.offline,s.radio,s.cellular,s.transfer,s.result,s.received,s.delivered,
                s.nearby,s.continuity,s.ringing,s.busy,s.receivedID!=null,s.document,s.photo,s.webcam,s.hotspot,
                s.listening,s.detecting,!s.missingBluetooth,!s.missingNotices,s.bond,
                on("sync"),on("drop"),on("handoff"),on("clip"),on("alerts"),on("preview"),on("calls"),on("bluetooth"),
                on("find"),on("webcam"),on("hotspot"),s.lockable,s.canOpen,on("openPages"),
                on("codes"),s.seesCodes,on("toggles"),s.policy,s.paired);
        if (r.raw.length==0 || Arrays.equals(r.raw,drawn)) return;
        drawn=r.raw;
        press=(int)r.number();
        int next=(int)r.number();
        for (long n=r.number();n>0;n--) {
            String key=r.text(), text=r.text();
            boolean sets=r.flag(), show=r.flag(), on=r.flag();
            if ("status".equals(key)) { displayStatus(text,next); continue; }
            if ("primary".equals(key)) { displayPrimary(text,on,press==4 || press==0); continue; }
            View view=views.get(key);
            if (view==null) continue;
            if (sets) label(view instanceof Item?((Item)view).title:(TextView)view,text);
            if (show && "STOP".equals(key) && view.getVisibility()!=VISIBLE) scroll.post(()->scroll.scrollTo(0,0));
            visible(view,show);
            enabled(view,on);
        }
    }
    private boolean on(String key) { return actions.enabled(key); }
}
