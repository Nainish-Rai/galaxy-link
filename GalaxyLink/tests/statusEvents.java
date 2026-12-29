package local.galaxylink;

import java.util.*;

final class StatusEvents {
    public static void main(String[] args) {
        Alerts service = new Alerts();
        Context app = service.getApplicationContext();
        service.onListenerConnected();
        assert (boolean) Link.status.get("alerts");
        int initial = Link.frames, initialReads = PhoneCalls.reads;
        for (int i=0; i<3600; i++) {
            app.battery(70,100);
            Handler.advance(1000);
        }
        System.out.printf("Virtual hour at constant charge: %d snapshot frames, %d call rescans, %d timer tasks%n",
                Link.frames-initial, PhoneCalls.reads-initialReads, Handler.runs);
        assert Link.frames==initial && PhoneCalls.reads==initialReads && Handler.runs==0;
        assert initial==4 && initialReads==1 && app.registrations==1;
        app.battery(-1,100);
        app.battery(1,0);
        app.battery(101,100);
        app.battery(69,100);
        app.battery(138,200);
        assert Link.frames==initial+1 && PhoneCalls.reads==initialReads && Link.status.get("battery").equals(69);
        Bridge.detecting=true;
        Bridge.stateChanged(service);
        assert (boolean) Link.status.get("auto") && Link.frames==initial+5 && app.registrations==1;

        Link.blocked=true;
        app.battery(68,100);
        app.battery(67,100);
        Bridge.retrySnapshot(service,"remove");
        Bridge.retrySnapshot(service,"dismissRefresh");
        Bridge.retrySnapshot(service,"reply");
        int dismissals=PhoneDismiss.runs;
        Handler.advance(1000);
        assert Handler.runs==1 && PhoneDismiss.runs==dismissals+1;
        Link.blocked=false;
        Handler.advance(1999);
        assert Link.status.get("battery").equals(69);
        Handler.advance(1);
        assert Link.status.get("battery").equals(67) && Handler.task==null;
        assert PhoneCalls.reads==initialReads+1 && Link.frames==initial+6;
        Bridge.retrySnapshot(service,"clip");
        assert Handler.task==null;
        Bridge.retrySnapshot(service,"call");
        Handler.advance(1000);
        assert PhoneCalls.reads==initialReads+2 && Handler.task==null;
        System.out.println("Invalid samples, battery changes, capability updates, targeted retries and backoff passed");

        Bridge.retrySnapshot(service,"media");
        BroadcastReceiver stale=app.receiver;
        Link.route=null;
        Bridge.stateChanged(service);
        assert app.receiver==null && Handler.task==null;
        Link.route=new Object();
        app.denied=true;
        Bridge.stateChanged(service);
        assert app.receiver==null && Handler.task!=null && Link.status.get("battery").equals(70);
        app.denied=false;
        Handler.advance(1000);
        assert Handler.task==null;
        int after=Link.frames;
        assert app.registrations==2 && Link.status.get("battery").equals(70);
        stale.onReceive(app,new Intent(10,100));
        assert Link.frames==after;
        service.onListenerDisconnected();
        service.onDestroy();
        assert !(boolean) Link.status.get("alerts") && Link.frames==after+4;
        app.battery(71,100);
        assert Link.frames==after+5 && Link.status.get("battery").equals(71);
        System.out.println("Reconnect, stale receiver, listener shutdown and independent battery reporting passed");
    }
}

// The app context and listener are separate to catch accidental service registrations.
class Context {
    static final int RECEIVER_NOT_EXPORTED=4;
    static final Context APP=new Context();
    BroadcastReceiver receiver;
    boolean denied;
    int registrations;
    Context getApplicationContext(){return APP;}
    SharedPreferences getSharedPreferences(String name,int mode){return new SharedPreferences();}
    <T> T getSystemService(Class<T> type){return type.cast(new BatteryManager());}
    Intent registerReceiver(BroadcastReceiver r,IntentFilter f,int flags){
        assert flags==RECEIVER_NOT_EXPORTED;
        return registerReceiver(r,f);
    }
    Intent registerReceiver(BroadcastReceiver r,IntentFilter f){
        assert this==APP && receiver==null;
        if (denied) throw new SecurityException();
        receiver=r; registrations++;
        return new Intent(70,100);
    }
    void unregisterReceiver(BroadcastReceiver r){assert r==receiver;receiver=null;}
    void battery(int level,int scale){if(receiver!=null)receiver.onReceive(this,new Intent(level,scale));}
}
class NotificationListenerService extends Context {void onDestroy(){}}
class SharedPreferences { boolean getBoolean(String key,boolean fallback){return fallback;} }
class Build {static class VERSION {static int SDK_INT=34;}}
class KeyguardManager {boolean isDeviceLocked(){return true;}}
class PowerManager {boolean isInteractive(){return false;}}
class BatteryManager {
    static final int BATTERY_PROPERTY_CAPACITY=4;
    static final String EXTRA_LEVEL="level",EXTRA_SCALE="scale";
    int getIntProperty(int key){return 70;}
}
abstract class BroadcastReceiver {public abstract void onReceive(Context c,Intent i);}
class IntentFilter {IntentFilter(String action){assert action.equals(Intent.ACTION_BATTERY_CHANGED);}}
class Intent {
    static final String ACTION_BATTERY_CHANGED="battery";
    int value,max;
    Intent(int v,int m){value=v;max=m;}
    String getAction(){return ACTION_BATTERY_CHANGED;}
    int getIntExtra(String key,int defaultValue){return key.equals("level")?value:max;}
}
class Handler {
    static long now,deadline;
    static Runnable task;
    static int runs;
    Handler(Looper l){}
    void postDelayed(Runnable r,long ms){assert task==null && ms>0;task=r;deadline=now+ms;}
    void removeCallbacks(Runnable r){if(task==r)task=null;}
    static void advance(long ms){
        long target=now+ms;
        while(task!=null && deadline<=target){now=deadline;Runnable r=task;task=null;runs++;r.run();}
        now=target;
    }
}
class Looper {static Looper getMainLooper(){return null;}}
class JSONException extends RuntimeException {}
class JSONObject {
    Map<String,Object> fields=new HashMap<>();
    JSONObject put(String key,Object value){fields.put(key,value);return this;}
    Object get(String key){return fields.get(key);}
}
class Link {
    static Object route=new Object();
    static JSONObject status;
    static int frames;
    static boolean blocked;
    static void start(Context c){}
    static String pairingAddress(){return "";}
    static Object sessionKey(){return route;}
    static boolean connected(){return route!=null;}
    static boolean supportsContinuity(){return connected();}
    static boolean supportsV2(){return connected();}
    static boolean send(JSONObject frame){
        assert connected();
        if(blocked){Bridge.retrySnapshot(Context.APP,(String)frame.get("kind"));return false;}
        frames++;status=frame;return true;
    }
}
class Feature {
    static void start(Alerts a){}
    static void stop(Alerts a){}
    static boolean enabled(Context c){return true;}
    static void stateChanged(Context c){}
}
class Handoff {static void stateChanged(Context c,boolean enabled){}}
class UniversalDrop extends Feature {}
class PhoneReplies extends Feature {}
class PhoneDismiss extends Feature {static int runs;static void stateChanged(Context c){runs++;}}
class PhonePhotos extends Feature {}
class PhoneWebcam extends Feature {}
class PhoneHotspot extends Feature {}
class PhoneFinder {static void publish(Context c){if(Link.connected())Link.frames++;}}
class PhoneMedia extends PhoneFinder {
    static void start(Alerts a){publish(a);}
    static void stop(){publish(Context.APP);}
}
class PhoneCalls extends PhoneFinder {
    static int reads;
    static void start(Alerts a){publish(a);}
    static void stop(){publish(Context.APP);}
    static void publish(Context c){if(Link.connected()){Link.frames++;reads++;}}
}
