package local.galaxylink;

import android.app.Activity;
import android.content.Context;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.lang.reflect.Field;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;

/**
 * Draws the production home screen offscreen in many states. home.sh compiles this once with the
 * 2.0 views and once with the Blood ones, then compares the pictures.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class HomeChecks implements GalaxyHome.Actions {
    private final HashMap<String,Boolean> preferences = new HashMap<>();
    private int actions;
    private GalaxyHome.Action last;
    public boolean enabled(String name) { return preferences.getOrDefault(name,true); }
    public void changed(String name,boolean on) { preferences.put(name,on); }
    public void perform(GalaxyHome.Action action,String id) { last = action; actions++; }
    public void navigating(boolean settings) {}

    private static int switches(View view) {
        if (view instanceof Switch) return 1;
        int n = 0;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup)view).getChildCount(); i++) n += switches(((ViewGroup)view).getChildAt(i));
        return n;
    }
    private static View find(View view,String label) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (label.contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())
                || (view instanceof TextView && label.contentEquals(((TextView)view).getText()))) return view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup)view).getChildCount(); i++) {
            View result = find(((ViewGroup)view).getChildAt(i),label);
            if (result != null) return result;
        }
        return null;
    }
    private static void click(View root,String label) {
        View node = find(root,label);
        while (node != null && !node.isClickable()) node = (View)node.getParent();
        assertTrue(label, node != null && node.isEnabled());
        node.performClick();
    }
    private static void set(Object state,String field,Object value) {
        try { Field f = state.getClass().getDeclaredField(field); f.setAccessible(true); f.set(state,value); }
        catch (NoSuchFieldException other) { /* The other build names the pairing state differently. */ }
        catch (IllegalAccessException e) { throw new AssertionError(e); }
    }

    private GalaxyHome.State connected() {
        GalaxyHome.State s = new GalaxyHome.State();
        s.route = "Wi-Fi";
        s.nearby = s.continuity = s.listening = s.detecting = true;
        s.radio = "Mac nearby · Bluetooth connected";
        s.cellular = "Ready if Wi-Fi and Bluetooth disconnect";
        return s;
    }

    private void draw(String name,Context c,GalaxyHome home,int width,int height) throws Exception {
        float d = c.getResources().getDisplayMetrics().density;
        int w = Math.round(width*d), h = Math.round(height*d);
        home.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
        home.layout(0,0,w,h);
        Bitmap shot = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        home.draw(new Canvas(shot));
        try (OutputStream out = new FileOutputStream(new File(System.getProperty("shots"),name + ".png"))) {
            assertTrue(shot.compress(Bitmap.CompressFormat.PNG,100,out));
        }
    }

    private void states(String theme,int width) throws Exception {
        Activity c = Robolectric.buildActivity(Activity.class).get();
        c.setTheme(theme.equals("dark") ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar);
        for (String mode : new String[]{"connected","offline","paused","incoming","files","busy","older","result","dropoff","clipoff","alertsoff","noaccess","settings","settingsmissing","pairing","paired"}) {
            preferences.clear();
            GalaxyHome home = new GalaxyHome(c,this);
            GalaxyHome.State s = connected();
            boolean editing = mode.startsWith("settings") || mode.startsWith("pair");
            switch (mode) {
                case "offline": s.route = ""; s.offline = "Looking for your Mac"; s.nearby = false; break;
                case "paused": s.route = ""; preferences.put("sync",false); home = new GalaxyHome(c,this); break;
                case "incoming": s.photo = s.page = s.webcam = s.hotspot = s.ringing = true; break;
                case "files": s.receivedID = "x"; s.document = true; s.transfer = "File saved in Downloads/Galaxy Link."; break;
                case "busy": s.busy = true; s.transfer = "Receiving from Mac · 12%\nSending to Mac · 40%"; break;
                case "older": s.continuity = false; break;
                case "result": s.result = "Mac received the text"; s.received = 3; s.delivered = 12; break;
                case "dropoff": preferences.put("drop",false); s.page = true; break;
                case "clipoff": preferences.put("clip",false); preferences.put("handoff",false); s.page = true; break;
                case "alertsoff": preferences.put("alerts",false); s.detecting = false; break;
                case "noaccess": s.listening = s.detecting = s.nearby = false; s.route = "Bluetooth"; break;
                case "settingsmissing": s.missingBluetooth = s.missingNotices = true; s.listening = false; preferences.put("calls",false); break;
                case "pairing": set(s,"pair","Pair Mac for Bluetooth calls"); set(s,"canPair",true); set(s,"bond",1); break;
                case "paired": set(s,"pair","Mac paired for Bluetooth"); set(s,"bond",3); break;
            }
            // Pass through another state first, so changes in place are drawn too.
            home.render(new GalaxyHome.State());
            if (editing) home.showSettings(true,null);
            home.render(s);
            draw(theme + "-" + mode,c,home,width,editing ? 2600 : 1100);
        }
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") public void light() throws Exception { states("light",360); }
    @Test @Config(qualifiers = "w360dp-h800dp-night-xhdpi") public void dark() throws Exception { states("dark",360); }
    @Test @Config(qualifiers = "w320dp-h800dp-xhdpi",fontScale = 1.4f) public void large() throws Exception { states("large",320); }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") public void actions() {
        Activity c = Robolectric.buildActivity(Activity.class).get();
        c.setTheme(android.R.style.Theme_Material_Light_NoActionBar);
        GalaxyHome home = new GalaxyHome(c,this);
        GalaxyHome.State state = connected();
        home.render(state);
        assertTrue(switches(home) == 17 && preferences.isEmpty() && actions == 0);
        click(home,"Send a file");
        assertTrue(actions == 1 && last == GalaxyHome.Action.FILE);
        click(home,"Send a photo");
        assertTrue(actions == 2 && last == GalaxyHome.Action.PHOTO);
        click(home,"Settings");
        assertTrue(home.inSettings());
        click(home,"Phone alerts on Mac");
        home.render(state);
        assertTrue(!enabled("alerts") && !find(home,"Reply from Mac").isEnabled());
        click(home,"Phone alerts on Mac");
        click(home,"Back");
        assertTrue(!home.inSettings() && enabled("alerts"));
        state.route = "";
        state.offline = "Looking for your Mac";
        home.render(state);
        click(home,"Retry connection");
        assertTrue(actions == 3 && last == GalaxyHome.Action.RETRY);
        state.route = "Wi-Fi";
        preferences.put("drop",false);
        home.render(state);
        click(home,"Open sharing settings");
        assertTrue(home.inSettings() && actions == 3);
        click(home,"Back");
        preferences.put("drop",true);
        click(home,"Settings");
        click(home,"Connect automatically");
        click(home,"Back");
        state.route = "";
        home.render(state);
        click(home,"Resume connection");
        assertTrue(enabled("sync"));
        View review = LimeDialogs.render(c);
        assertNotNull(find(review,"Open webpage"));
    }
}
