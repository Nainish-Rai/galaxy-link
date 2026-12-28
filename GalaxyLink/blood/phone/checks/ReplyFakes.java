package local.galaxylink;

import java.util.*;

/** The hub and link the 2.0 reply and dismissal tests expect, with byte frames. */
class Bridge {
    static boolean continuity=true, listening, v2;
    static String off="";
    static void start(Context c){}
    static void listenerChanged(Context c){stateChanged(c);}
    static void retrySnapshot(Context c,String kind){throw new AssertionError(kind);}
    static void stateChanged(Context c){AlertActions.stateChanged(c);}
    static boolean enabled(Context c,String name){return !name.equals(off);}
    static String fresh(){return UUID.randomUUID().toString();}
    static String digest(String s){
        try { return Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(Core.utf8(s))); }
        catch (java.security.GeneralSecurityException e) { throw new AssertionError(e); }
    }
    static JSONObject message(String kind,Object...fields){
        JSONObject m=new JSONObject(); m.put("kind",kind);
        for(int i=0;i<fields.length;i+=2) if(fields[i+1]!=null) m.put((String)fields[i],fields[i+1]);
        return m;
    }
}
class Link {
    private static final IdentityHashMap<Object,Long> ids=new IdentityHashMap<>();
    static Object session=new Object();
    static JSONObject last;
    static long session(){return session==null?0:ids.computeIfAbsent(session,s->(long)ids.size()+1);}
    static boolean connected(){return session!=null;}
    static boolean send(byte[] frame){
        if(!connected() || frame.length==0) return false;
        last=JSONObject.parse(frame);
        return true;
    }
    static boolean send(byte[] frame,String snapshot){return send(frame);}
}
class PhoneReplies {
    static void receive(Context c,JSONObject m){AlertActions.reply(c,m.line());}
    static void stateChanged(Context c){AlertActions.stateChanged(c);}
}
class PhoneDismiss {
    static void receive(Context c,JSONObject m){AlertActions.dismiss(c,m.line());}
    static void stateChanged(Context c){AlertActions.stateChanged(c);}
}
class PhoneDeliveries {
    static void start(Alerts a) {} static void stop() {}
    static void posted(Alerts a, StatusBarNotification s) {} static void removed(Alerts a, StatusBarNotification s) {}
}
class PhoneCodes { static void posted(Alerts a, StatusBarNotification s) {} }
