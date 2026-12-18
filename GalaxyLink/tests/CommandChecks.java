package local.galaxylink;

import android.content.Context;
import org.json.*;
import java.util.UUID;

// Only the command decoder and Android JSON/runtime are real. The command sinks
// are local counters. No calls, media, alarms or connections are opened.
class Link {
    static boolean online=true;
    static JSONObject reply;
    static boolean connected(){ return online; }
    static boolean send(JSONObject m){ reply=m; return true; }
}
class Bridge {
    static boolean sync=true;
    static boolean enabled(Context c,String key){ return sync && "sync".equals(key); }
    static JSONObject message(String kind,Object... fields) {
        try {
            JSONObject m=new JSONObject().put("kind",kind);
            for (int i=0;i<fields.length;i+=2) m.put((String)fields[i],fields[i+1]);
            return m;
        } catch(JSONException e){ throw new AssertionError(e); }
    }
}
class PhoneMedia {
    static int count;
    static String command(Context c,String a,String t){ count++; return null; }
}
class PhoneFinder {
    static int count;
    static String command(Context c,String a,String t){ count++; return null; }
}
class PhoneCalls {
    static boolean active;
    static boolean inCall(){ return active; }
    static int count;
    static String command(Context c,String a,String t){ count++; return null; }
}

public class CommandChecks {
    static JSONObject frame(String action){
        return Bridge.message("control","id",UUID.randomUUID().toString(),"at",System.currentTimeMillis(),
                "action",action,"target",UUID.randomUUID().toString());
    }
    static void check(boolean ok){ if(!ok) throw new AssertionError(); }
    static void run(JSONObject frame,Boolean ok) throws Exception {
        Link.reply=null;
        PhoneCommands.receive(null,new JSONObject(frame.toString()));
        if (ok==null) {check(Link.reply==null);return;}
        check(Link.reply!=null && "controlResult".equals(Link.reply.getString("kind")));
        check(frame.getString("id").equals(Link.reply.getString("id")));
        check(ok==Link.reply.getBoolean("ok"));
    }
    public static void main(String[] args) throws Exception {
        JSONObject play=frame("mediaPlay");
        run(play,true);
        run(play,false);
        run(play.put("id",play.getString("id").toUpperCase(java.util.Locale.ROOT)),false);
        run(frame("mediaNext").put("at",System.currentTimeMillis()-12000),false);
        run(frame("answer").put("at",System.currentTimeMillis()+9000),false);
        run(frame("hangup").put("at","1"),null);
        run(frame("answer").put("target","1-2-3-4-5"),null);
        run(frame("ring").put("another","field"),null);
        run(frame("other"),false);
        Link.online=false;run(frame("ring"),null);Link.online=true;
        Bridge.sync=false;run(frame("mediaPause"),null);Bridge.sync=true;
        PhoneCalls.active=true;
        run(frame("ring"),false);run(frame("stopRing"),true);
        PhoneCalls.active=false;run(frame("ring"),true);
        for(String action:new String[]{"mediaNext","mediaPrevious","mediaPause","answer","decline","hangup"})
            run(frame(action),true);
        check(PhoneMedia.count==4 && PhoneFinder.count==2 && PhoneCalls.count==3);
        for(int i=0;i<117;i++) run(frame("mediaNext"),true);
        run(frame("answer"),false);
        check(PhoneCalls.count==3 && PhoneMedia.count==121);
        System.out.println("Android command dispatch, replay, limits, timestamp, shape, call and disconnect guards passed");
    }
}
