package local.galaxylink;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.loader.ResourcesLoader;
import android.content.res.loader.ResourcesProvider;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Switch;
import android.widget.TextView;
import java.io.File;
import java.util.HashMap;

/** Offscreen only. No activity or service runs, and no actual settings are read. */
public final class HomePreview implements GalaxyHome.Actions {
    private final HashMap<String,Boolean> preferences=new HashMap<>();
    private int actions;
    private GalaxyHome.Action last;
    public boolean enabled(String name) { return preferences.getOrDefault(name,true); }
    public void changed(String name,boolean on) { preferences.put(name,on); }
    public void perform(GalaxyHome.Action action,String id) { last=action; actions++; }
    public void navigating(boolean settings) {}

    private static Context context(String apk,int width,boolean large,boolean dark) throws Exception {
        if (Looper.getMainLooper()==null) Looper.prepareMainLooper();
        Class<?> thread=Class.forName("android.app.ActivityThread");
        Object runtime=thread.getMethod("systemMain").invoke(null);
        Context system=(Context)thread.getMethod("getSystemContext").invoke(runtime);
        Configuration config=new Configuration();
        config.uiMode=dark?Configuration.UI_MODE_NIGHT_YES:Configuration.UI_MODE_NIGHT_NO;
        config.densityDpi=320;
        config.screenWidthDp=width;
        config.screenHeightDp=800;
        config.fontScale=large?1.4f:1f;
        Context c=system.createConfigurationContext(config);
        ResourcesLoader loader=new ResourcesLoader();
        try (ParcelFileDescriptor fd=ParcelFileDescriptor.open(new File(apk),ParcelFileDescriptor.MODE_READ_ONLY)) {
            loader.addProvider(ResourcesProvider.loadFromApk(fd));
            c.getResources().addLoaders(loader);
        }
        return new ContextThemeWrapper(c,dark?android.R.style.Theme_Material_NoActionBar:
                android.R.style.Theme_Material_Light_NoActionBar);
    }

    private static int switches(View view) {
        if (view instanceof Switch) return 1;
        int n=0;
        if (view instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)view;
            for (int i=0;i<g.getChildCount();i++) n+=switches(g.getChildAt(i));
        }
        return n;
    }
    private static View find(View view,String label) {
        if (view.getVisibility()!=View.VISIBLE) return null;
        if (label.contentEquals(view.getContentDescription()==null?"":view.getContentDescription())
                || (view instanceof TextView && label.contentEquals(((TextView)view).getText()))) return view;
        if (view instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)view;
            for (int i=0;i<g.getChildCount();i++) {
                View result=find(g.getChildAt(i),label);
                if (result!=null) return result;
            }
        }
        return null;
    }
    private static void check(boolean value) {
        if (!value) throw new AssertionError("Unexpected interaction or missing view");
    }
    private static void click(View root,String label) {
        View node=find(root,label);
        while (node!=null && !node.isClickable()) node=(View)node.getParent();
        check(node!=null && node.isEnabled());
        boolean handled=node.performClick();
        check(handled || node instanceof Switch);
    }

    private View home(Context c,String mode) {
        GalaxyHome home=new GalaxyHome(c,this);
        GalaxyHome.State state=new GalaxyHome.State();
        state.route="Wi-Fi";
        state.nearby=state.continuity=state.listening=state.detecting=true;
        state.radio="Mac nearby · Bluetooth connected";
        state.cellular="Ready if Wi-Fi and Bluetooth disconnect";
        home.render(state);
        check(switches(home)==17 && preferences.isEmpty() && actions==0);
        click(home,"Send a file");
        check(actions==1 && last==GalaxyHome.Action.FILE);
        click(home,"Send a photo");
        check(actions==2 && last==GalaxyHome.Action.PHOTO);
        click(home,"Settings");
        check(home.inSettings());
        click(home,"Phone alerts on Mac");
        home.render(state);
        check(!enabled("alerts") && !find(home,"Reply from Mac").isEnabled());
        click(home,"Phone alerts on Mac");
        click(home,"Back");
        check(!home.inSettings() && enabled("alerts"));
        if (mode.equals("settings")) click(home,"Settings");
        if (mode.equals("offline")) {
            state.route="";
            state.offline="Looking for your Mac";
            state.nearby=false;
        }
        if (mode.equals("incoming")) {
            state.photo=true;
            state.page=true;
            state.ringing=true;
        }
        home.render(state);
        check(actions==2);
        return home;
    }

    public static void main(String[] args) throws Exception {
        String mode=args[1];
        boolean large=mode.equals("large"),dark=mode.equals("dark");
        int width=large?320:360;
        Context c=context(args[0],width,large,dark);
        View screen=mode.equals("dialog")?LimeDialogs.render(c):new HomePreview().home(c,mode);
        screen.setLayoutDirection(c.getResources().getConfiguration().getLayoutDirection());
        float density=c.getResources().getDisplayMetrics().density;
        int w=Math.round(width*density), h=Math.round(800*density);
        screen.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
        screen.layout(0,0,w,h);
        Bitmap shot=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        screen.draw(new Canvas(shot));
        if (!shot.compress(Bitmap.CompressFormat.PNG,100,System.out)) throw new AssertionError();
        System.out.flush();
    }
}
