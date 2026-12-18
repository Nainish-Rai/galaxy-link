package local.galaxylink;

import java.nio.ByteBuffer;
import java.util.*;
import java.util.function.BooleanSupplier;

class Context { Context getApplicationContext() { return this; } }
class Activity extends Context { void startActivity(String id) {} }
class WebcamActivity extends Activity {
    boolean permitted=true, focused=true, closed;
    boolean hasPermission() { return permitted; }
    boolean hasWindowFocus() { return focused; }
    void closePreview() { closed=true; }
}
class JSONObject extends HashMap<String,Object> {
    Object opt(String key) { return get(key); }
    long optLong(String key) { return (long)get(key); }
    int optInt(String key) { return (int)get(key); }
    String optString(String key,String missing) { return get(key) instanceof String ? (String)get(key) : missing; }
    int length() { return size(); }
}
class SystemClock {
    static long now=0;
    static long elapsedRealtime(){return now;}
}
class Looper { static Looper getMainLooper() {return null;} }
class Handler {
    static Runnable watcher;
    boolean deferred;
    Runnable work;
    Handler(Looper l){}
    boolean post(Runnable r) {if(deferred)work=r;else r.run(); return true;}
    void postDelayed(Runnable r,int ms){watcher=r;}
    void removeCallbacks(Runnable r){if(r==watcher)watcher=null;}
}
class Base64 {
    static final int NO_WRAP=2;
    static String encodeToString(byte[] b,int mode){return java.util.Base64.getEncoder().encodeToString(b);}
}
class Bridge {
    static boolean v2=true, allowed=true, unlocked=true;
    static boolean enabled(Context c,String key){return allowed;}
    static boolean unlocked(Context c){return unlocked;}
    static JSONObject message(String kind,Object... fields) {
        JSONObject m=new JSONObject();
        m.put("kind",kind);
        for (int i=0;i<fields.length;i+=2)m.put((String)fields[i],fields[i+1]);
        return m;
    }
}
class Link {
    static int session=1, frames=0;
    static boolean wifi=true;
    static JSONObject last;
    static boolean send(JSONObject msg) { last=msg;return true; }
    static class ImageRoute {
        int pair=session;
        boolean current(){return pair==session;}
        boolean wifi(){return wifi;}
        boolean sendChunk(JSONObject m, BooleanSupplier active) throws InterruptedException {
            if(!active.getAsBoolean())return false;
            last=m;
            frames++;
            return true;
        }
    }
}
class WebcamChecks {
    static String id(){return UUID.randomUUID().toString();}
    static JSONObject command(String id,String action,int seq) {
        return Bridge.message("webcam","id",id,"action",action,"seq",seq,"at",System.currentTimeMillis());
    }
    static void state(String state){assert state.equals(Link.last.get("state"));}
    static void pack(int rotation,int[] luminance,int[] vu) {
        byte[] actual=new byte[12];
        // Four-by-two image. Includes an input prefix, padded luminance rows
        // and interleaved chroma channels of pixel stride two.
        ByteBuffer y=ByteBuffer.wrap(new byte[]{99,1,2,3,4,99,99,5,6,7,8});
        y.position(1);
        ByteBuffer u=ByteBuffer.wrap(new byte[]{9,99,10});
        ByteBuffer v=ByteBuffer.wrap(new byte[]{11,99,12});
        WebcamPixels.pack(actual,4,2,rotation,0,y,6,1);
        WebcamPixels.pack(actual,4,2,rotation,1,u,4,2);
        WebcamPixels.pack(actual,4,2,rotation,2,v,4,2);
        for(int i=0;i<8;i++)assert actual[i]==luminance[i];
        for(int i=0;i<4;i++)assert actual[8+i]==vu[i];
    }
    public static void main(String[] ignored) {
        pack(0,new int[]{1,2,3,4,5,6,7,8},new int[]{11,9,12,10});
        pack(90,new int[]{5,1,6,2,7,3,8,4},new int[]{11,9,12,10});
        pack(180,new int[]{8,7,6,5,4,3,2,1},new int[]{12,10,11,9});
        pack(270,new int[]{4,8,3,7,2,6,1,5},new int[]{12,10,11,9});
        System.out.println("Camera YUV plane stride, VU order and all four image rotations passed");

        Context app=new Context();
        WebcamActivity ui=new WebcamActivity();
        String first=id();
        JSONObject start=command(first,"start",0);
        Bridge.v2=false;
        PhoneWebcam.receive(app,start);
        assert Link.last==null && !PhoneWebcam.pending();
        Bridge.v2=true;
        Link.wifi=false;
        PhoneWebcam.receive(app,start);
        assert Link.last==null && !PhoneWebcam.pending();
        Link.wifi=true;
        Bridge.allowed=false;
        PhoneWebcam.receive(app,start);
        state("denied");
        assert !PhoneWebcam.pending();
        Bridge.allowed=true;
        JSONObject stale=command(id(),"start",0);
        stale.put("at",System.currentTimeMillis()-20_000);
        PhoneWebcam.receive(app,stale);
        assert !PhoneWebcam.pending();
        PhoneWebcam.receive(app,start);
        state("waiting");
        assert PhoneWebcam.pending() && !PhoneWebcam.ready(ui);
        PhoneWebcam.receive(app,command(id(),"start",0));
        state("busy");
        assert !PhoneWebcam.attach(ui,id()) && !PhoneWebcam.approve(ui);
        assert PhoneWebcam.attach(ui,first);
        assert !PhoneWebcam.attach(new WebcamActivity(),first) && !PhoneWebcam.pending();
        ui.permitted=false;
        assert !PhoneWebcam.approve(ui);
        ui.permitted=true;
        ui.focused=false;
        assert !PhoneWebcam.approve(ui);
        ui.focused=true;
        Bridge.unlocked=false;
        assert !PhoneWebcam.approve(ui);
        Bridge.unlocked=true;
        Handler worker=new Handler(null);
        byte[] jpeg=new byte[]{1,2,3};
        PhoneWebcam.publish(ui,jpeg,worker);
        assert Link.frames==0;
        assert PhoneWebcam.approve(ui) && !PhoneWebcam.approve(ui);
        state("live");
        System.out.println("Wi-Fi, user approval, lock, foreground, permission, replay and expiry gates passed");

        PhoneWebcam.publish(ui,jpeg,worker);
        assert Link.frames==1 && Link.last.optInt("seq")==1 && !PhoneWebcam.ready(ui);
        PhoneWebcam.publish(ui,jpeg,worker);
        assert Link.frames==1;
        PhoneWebcam.receive(app,command(id(),"ack",1));
        PhoneWebcam.receive(app,command(first,"ack",2));
        assert !PhoneWebcam.ready(ui);
        PhoneWebcam.receive(app,command(first,"ack",1));
        assert PhoneWebcam.ready(ui);
        worker.deferred=true;
        PhoneWebcam.publish(ui,jpeg,worker);
        assert worker.work!=null;
        Link.session++;
        PhoneWebcam.stateChanged(app);
        worker.work.run();
        assert Link.frames==1 && ui.closed && !PhoneWebcam.ready(ui);
        PhoneWebcam.receive(app,start);
        assert !PhoneWebcam.pending();
        System.out.println("Outstanding frame limit, exact acknowledgments and queued frame cancellation passed");

        for (int i=0;i<7;i++) {
            String next=id();
            ui=new WebcamActivity();
            PhoneWebcam.receive(app,command(next,"start",0));
            assert PhoneWebcam.attach(ui,next);
            if (i==0) {
                SystemClock.now+=60_001;
                assert !PhoneWebcam.approve(ui);
                Handler.watcher.run();
                state("expired");
            } else {
                assert PhoneWebcam.approve(ui);
                if(i==1) {
                    SystemClock.now+=10_001;
                    Handler.watcher.run();
                    state("expired");
                } else if(i==2) {
                    Bridge.unlocked=false;
                    Handler.watcher.run();
                    Bridge.unlocked=true;
                } else if(i==3) {
                    Bridge.allowed=false;
                    PhoneWebcam.stateChanged(app);
                    Bridge.allowed=true;
                } else if(i==4 || i==5) {
                    if(i==4) ui.focused=false;
                    else ui.permitted=false;
                    Handler.watcher.run();
                    state("stopped");
                } else {
                    PhoneWebcam.receive(app,command(id(),"stop",0));
                    assert !ui.closed;
                    PhoneWebcam.receive(app,command(next,"stop",0));
                    state("stopped");
                }
            }
            assert ui.closed && Handler.watcher==null;
        }
        System.out.println("Phone cancellation, unanswered requests, missing ACK, locking, focus loss, permission revocation and opt-out passed");
    }
}
