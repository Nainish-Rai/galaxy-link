package local.galaxylink;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.*;
import android.os.Build;
import android.view.*;
import android.widget.*;

import static local.galaxylink.HomeGlyph.Kind.*;

/** Pure view hierarchy. The activity supplies live state and owns every privileged action. */
final class GalaxyHome extends LinearLayout {
    enum Action {
        RETRY, FILE, DOCUMENT, PHOTO, CLIPBOARD, CANCEL, RECEIVED, STOP, PAGE, CAMERA, WEBCAM,
        HOTSPOT, BLUETOOTH, REQUEST_NOTICES, LISTENER, COPY_DETECTION, TEST, PAIR
    }

    interface Actions {
        boolean enabled(String key);
        void changed(String key, boolean on);
        void perform(Action action, String id);
        void navigating(boolean settings);
    }

    static final class State {
        String route="", offline="", radio="", cellular="", transfer="", result="", pair="";
        String receivedID;
        int received, delivered;
        boolean nearby, continuity, ringing, busy, document, photo, webcam, hotspot, page;
        boolean listening, detecting, missingBluetooth, missingNotices, canPair;
    }

    private final Lime ui;
    private final Actions actions;
    private final ScrollView scroll;
    private final LinearLayout home, preferences, inbox;
    private final TextView heading, quickHeading, status, route, transfer, feedback, clipState, alertState;
    private final TextView radio, mobile, detail, permissionHint;
    private final View settings, back, stop, cancel;
    private final Item received, reviewPage, reviewPhoto, reviewWebcam, reviewHotspot;
    private final View files, sendPhoto, clipboard, test, allowBluetooth, allowNotices;
    private final Button primary, listener, copy, pair;
    private final Switch connect, replies, callActions;
    private final View sharingSection, clipboardSection, notificationSection;
    private int previousY;
    private boolean connected, busy;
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

        stop=actionButton("Stop ringing",Action.STOP);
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

        inbox=ui.append(content,column(),8);
        reviewPage=request(WEB,"Review webpage",Action.PAGE);
        reviewPhoto=request(CAMERA,"Review photo request",Action.CAMERA);
        reviewWebcam=request(CAMERA,"Review webcam request",Action.WEBCAM);
        reviewHotspot=request(HOTSPOT,"Open Mobile Hotspot settings",Action.HOTSPOT);
        transfer=ui.append(inbox,ui.text("",14,ui.fg2,400),8);
        transfer.setFontFeatureSettings("tnum");
        cancel=ui.append(inbox,actionButton("Cancel transfers",Action.CANCEL),8);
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
        route=ui.append(summary,ui.text("",14,ui.fg2,400),4);
        Configuration config=context.getResources().getConfiguration();
        if (config.screenWidthDp>=320 && config.fontScale<1.5f) {
            int size=config.screenWidthDp<360 || config.fontScale>1.15f ? 88 : 112;
            device.addView(icon(MAC,ui.fg,size),new LayoutParams(dp(size),dp(88)));
        }
        primary=ui.append(card,ui.button("Send a file",true,v->mainAction()),20);
        primary.setCompoundDrawablePadding(dp(8));
        feedback=ui.append(home,ui.text("",14,ui.fg2,400),8);
        feedback.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        quickHeading=section(home,"Quick actions");
        clipboard=row(home,CLIPBOARD,"Send clipboard","Text or an image",SEND,v->perform(Action.CLIPBOARD));
        sendPhoto=row(home,PHOTO,"Send a photo","Paste on your Mac",NEXT,v->perform(Action.PHOTO));
        files=row(home,DOCUMENT,"Continue a document","Send a copy with Handoff",NEXT,v->perform(Action.DOCUMENT));
        section(home,"Sync");
        clipState=summaryRow(home,CLIPBOARD,"Clipboard",v->openClipboard());
        alertState=summaryRow(home,BELL,"Notifications",v->openNotifications());
        permissionHint=ui.append(home,ui.text("Allow notification access in Settings to keep Galaxy Link connected in the background.",14,ui.fg2,400),8);

        preferences=ui.append(content,column(),0);
        // Bind each switch only after restoring its value. Rendering never performs an action.
        section(preferences,"Connection");
        connect=option("sync","Connect automatically");
        if (Build.VERSION.SDK_INT>=31) {
            option("bluetooth","Bluetooth fallback");
            radio=note("");
            allowBluetooth=settingAction("Allow nearby devices",Action.BLUETOOTH);
            option("mobile","Mobile data fallback");
            mobile=note("");
            note("PeerJS and Google STUN help find your Mac. Data goes directly between devices. Carrier rates may apply.");
        } else {
            radio=mobile=null;
            allowBluetooth=null;
        }
        option("hotspot","Hotspot requests from Mac");
        note("Review requests here. Only you can turn on Mobile Hotspot. Carrier rates may apply.");
        allowNotices=settingAction("Allow Galaxy Link notifications",Action.REQUEST_NOTICES);

        sharingSection=section(preferences,"Sharing");
        option("drop","Universal Drop");
        note("Choose Drop to Mac in the share menu. Incoming files go to Downloads/Galaxy Link.");
        option("handoff","Handoff");
        note("Choose Continue on Mac in your browser. Documents use Universal Drop.");
        option("photos","Camera and recent photos");
        note("Approve each photo request on this phone. Files use Universal Drop.");
        option("webcam","Galaxy Webcam");
        note("Video runs only while the webcam screen is open on shared Wi-Fi.");

        clipboardSection=section(preferences,"Clipboard");
        option("clip","Clipboard sync");
        note("Sync text both ways. In Gallery, choose Share → Send to Mac for photos.");
        note("For automatic copies, enable Galaxy Link copy detection in Accessibility → Installed apps. A brief window opens when you copy. You can also use the Copy to Mac tile in Quick Settings.");
        copy=settingAction("Set up copy detection",Action.COPY_DETECTION);
        detail=note("");
        detail.setFontFeatureSettings("tnum");

        notificationSection=section(preferences,"Notifications");
        option("alerts","Phone alerts on Mac");
        option("preview","Show alert previews");
        replies=option("replies","Reply from Mac");
        option("dismiss","Dismiss alerts from Mac");
        note("Replies require alerts, previews and notification access. Turn off previews to send only app names.");
        note("Notification access keeps Galaxy Link running in the background.");
        listener=settingAction("Allow notification access",Action.LISTENER);
        test=settingAction("Send a test alert",Action.TEST);

        section(preferences,"Control from Mac");
        option("media","Media controls");
        note("Turn off alert previews to hide the track and artist.");
        option("find","Find my phone");
        note("Ring for up to 30 seconds at your current alarm volume.");
        option("calls","Call status on Mac");
        callActions=option("callActions","Allow call controls");
        note("Call status excludes names and numbers. To stop hands-free controls, disconnect Bluetooth Calls on your Mac separately.");
        pair=settingAction("Pair Mac for Bluetooth calls",Action.PAIR);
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

    private void openNotifications() { showSettings(true,notificationSection); }
    private void openClipboard() { showSettings(true,clipboardSection); }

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
        if (!connect.isChecked()) connect.setChecked(true);
        else if (!connected) perform(Action.RETRY);
        else if (!actions.enabled("drop")) showSettings(true,sharingSection);
        else if (!busy) perform(Action.FILE);
    }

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

    private void displayPrimary(boolean enabled,boolean drop) {
        String next=!connect.isChecked()?"Resume connection":!connected?"Retry connection":
                !drop?"Open sharing settings":"Send a file";
        if (!next.equals(primaryTitle) || enabled!=primary.isEnabled()) {
            primaryTitle=next;
            primary.setEnabled(enabled);
            if (connected && drop) {
                android.text.SpannableString label=new android.text.SpannableString(next+"  \ufffc");
                android.text.style.ImageSpan arrow=new android.text.style.ImageSpan(
                        new HomeGlyph(SEND,enabled?ui.onAccent:ui.disabled,dp(16)),
                        android.text.style.ImageSpan.ALIGN_CENTER);
                label.setSpan(arrow,label.length()-1,label.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                primary.setText(label);
            } else primary.setText(next);
            primary.setContentDescription(next);
        }
    }

    void render(State s) {
        connected=!s.route.isEmpty();
        busy=s.busy;
        boolean sync=connect.isChecked(), drop=actions.enabled("drop"), handoff=actions.enabled("handoff");
        boolean clip=actions.enabled("clip"), alerts=actions.enabled("alerts");
        boolean ready=connected && s.continuity && sync;
        String badge=connected?"Connected":sync?"Waiting":"Paused";
        if (!badge.contentEquals(status.getText())) {
            status.setText(badge);
            status.setTextColor(ui.fg2);
            status.setCompoundDrawablesRelative(new HomeGlyph(DOT,
                    connected?ui.success:sync?ui.warn:ui.fg3,dp(8)),null,null,null);
        }
        label(route,connected?s.route+(s.nearby?" · Nearby":""):sync?s.offline:"Automatic connection is off");
        displayPrimary(!connected || !drop || ready && !busy,drop);
        if (s.ringing && stop.getVisibility()!=VISIBLE) scroll.post(()->scroll.scrollTo(0,0));
        visible(stop,s.ringing);
        String request=s.transfer;
        if (connected && !ready && (drop||handoff)) request="Update Galaxy Link on your Mac to share files.";
        label(transfer,request);
        visible(transfer,!request.isEmpty());
        visible(cancel,busy);
        visible(reviewPage,s.page && handoff);
        visible(reviewPhoto,s.photo);
        visible(reviewWebcam,s.webcam);
        visible(reviewHotspot,s.hotspot);
        visible(received,s.receivedID!=null);
        received.setTag(s.receivedID);
        label(received.title,s.document?"Review document from Mac":"View received file");
        boolean hasRequests=s.photo || s.webcam || s.hotspot || s.page && handoff;
        visible(inbox,hasRequests || busy || !request.isEmpty() || s.receivedID!=null);
        visible(quickHeading,clip || drop && handoff);
        visible(clipboard,clip);
        visible(sendPhoto,clip);
        visible(files,drop && handoff);
        enabled(clipboard,connected && sync);
        enabled(sendPhoto,connected && sync);
        enabled(files,ready && !busy);
        label(feedback,s.result); visible(feedback,!s.result.isEmpty());
        label(clipState,!clip?"Off":s.detecting?"Automatic":"Manual");
        label(alertState,!alerts?"Off":s.listening?"On":"Set up");
        visible(permissionHint,sync && !s.listening);
        enabled(replies,s.listening && alerts && actions.enabled("preview"));
        enabled(callActions,actions.enabled("calls"));
        visible(allowNotices,s.missingNotices);
        if (radio!=null) {
            label(radio,s.radio);
            label(mobile,s.cellular);
            visible(allowBluetooth,actions.enabled("bluetooth") && s.missingBluetooth);
        }
        visible(pair,!s.pair.isEmpty());
        enabled(pair,s.canPair);
        if (!s.pair.isEmpty()) label(pair,s.pair);
        label(listener,s.listening?"Manage notification access":"Allow notification access");
        label(copy,s.detecting?"Manage copy detection":"Set up copy detection");
        enabled(test,connected && s.listening && alerts);
        label(detail,"Text received  "+s.received+"   ·   Sent to Mac  "+s.delivered);
    }
}
