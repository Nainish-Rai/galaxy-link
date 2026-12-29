package local.galaxylink;

import java.util.*;

class CallChecks {
    private static final Alerts service = new Alerts();
    private static void check(boolean b) { if (!b) throw new AssertionError(Link.state.toString()); }
    private static String target() { return (String)Link.state.get("target"); }
    private static boolean can(String role) { return (boolean)Link.state.get("can"+role); }
    private static void state(String state) {
        check(Link.state.get("state").equals(state));
        check(Link.state.size() == 6 && !Link.state.toString().contains("private"));
        if (!state.equals("idle")) UUID.fromString(target());
    }
    private static String command(String action, String target) {
        return PhoneCalls.command(service, action, target);
    }
    private static void post(StatusBarNotification... events) {
        service.events = events;
        PhoneCalls.posted(events[0]);
    }
    public static void main(String[] args) {
        PhoneCalls.start(service);
        state("idle");
        service.unavailable = true;
        PhoneCalls.publish(service);
        check(Bridge.retries == 1 && !((Boolean)Link.state.get("enabled")));
        service.unavailable = false;
        PhoneCalls.publish(service);
        check(Bridge.retries == 1 && ((Boolean)Link.state.get("enabled")));
        StatusBarNotification incoming = new StatusBarNotification(1);
        Notification n = incoming.n;
        PendingIntent answer = n.actions[0].actionIntent;
        PendingIntent decline = n.actions[1].actionIntent;
        post(incoming);
        state("ringing");
        String first = target();
        check(PhoneCalls.inCall() && can("Answer") && can("Decline") && !can("Hangup"));
        check(command("anything",first)!=null && command("answer","bad-id")!=null);
        check(answer.sent == 0 && decline.sent == 0);
        check(command("answer",first)==null && answer.sent==1);
        check(command("decline",first)!=null && decline.sent==0);
        check(!can("Answer") && !can("Decline"));
        StatusBarNotification ongoing = new StatusBarNotification(2);
        post(ongoing);
        state("active");
        check(!target().equals(first) && !can("Answer") && can("Hangup"));
        check(command("hangup",first)!=null);
        check(command("hangup",target())==null && ongoing.n.actions[0].actionIntent.sent==1);
        service.events = new StatusBarNotification[0];
        PhoneCalls.removed(ongoing);
        state("idle");
        check(!PhoneCalls.inCall());
        post(incoming);
        check(!target().equals(first));
        check(command("decline",target())==null && decline.sent==1);
        System.out.println("Incoming, ongoing, removal, generic state only and single-use action checks passed");

        StatusBarNotification replacement = new StatusBarNotification(1);
        post(replacement);
        String old = target();
        replacement.posted++;
        check(command("answer",old)!=null && replacement.n.actions[0].actionIntent.sent==0);
        check(!old.equals(target()));
        old = target();
        service.events = new StatusBarNotification[0];
        check(command("answer",old)!=null);
        state("idle");
        ongoing.key = "private-second-call";
        post(incoming,ongoing);
        check(!can("Answer") && !can("Decline") && !can("Hangup"));
        String ambiguous = target();
        service.events = new StatusBarNotification[] {incoming};
        PhoneCalls.removed(ongoing);
        check(can("Answer") && !ambiguous.equals(target()));
        System.out.println("Changed and absent notifications, ambiguous calls and stale target rejection passed");

        incoming.pkg = "other";
        post(incoming);
        check(!can("Decline") && !can("Answer"));
        incoming.pkg = "dialer";
        incoming.user = "work";
        PhoneCalls.publish(service);
        state("idle");
        incoming.user = "owner";
        n.visibility = Notification.VISIBILITY_SECRET;
        post(incoming);
        state("idle");
        n.visibility = 0;
        n.actions[0].requiresAuthentication = true;
        post(incoming);
        check(!can("Answer"));
        n.actions[0].requiresAuthentication = false;
        answer.uid = 42;
        post(incoming);
        check(!can("Answer"));
        answer.uid = 7;
        answer.immutable = false;
        post(incoming);
        check(!can("Answer"));
        answer.immutable = true;
        n.extras.put(Notification.EXTRA_CALL_IS_VIDEO,true);
        post(incoming);
        check(!can("Answer") && can("Decline"));
        n.extras.remove(Notification.EXTRA_CALL_IS_VIDEO);
        n.extras.remove(Notification.EXTRA_ANSWER_INTENT);
        post(incoming);
        check(!can("Answer") && can("Decline"));
        System.out.println("Untrusted app, wrong user, secret call, locked action, wrong creator, video and missing role checks passed");

        StatusBarNotification samsung = new StatusBarNotification(1);
        samsung.pkg = "com.samsung.android.incallui";
        for (Notification.Action a : samsung.n.actions) a.actionIntent.pkg = samsung.pkg;
        post(samsung);
        check(!can("Answer") && !can("Decline"));
        PackageManager.systemSigned = samsung.pkg;
        post(samsung);
        check(can("Answer") && can("Decline"));
        samsung.n.actions[1].actionIntent.canceled = true;
        check(command("decline",target()) != null && !can("Answer") && !can("Decline"));
        check(samsung.n.actions[1].actionIntent.sent == 0);
        System.out.println("Samsung system signature and canceled action checks passed");

        StatusBarNotification legacy = new StatusBarNotification(1);
        legacy.n.extras.clear();
        legacy.n.actions[0].title = "Answer";
        legacy.n.actions[1].title = "Reject";
        post(legacy);
        state("ringing");
        check(can("Answer") && can("Decline"));
        legacy.n.actions[0].title = "Answer with video";
        post(legacy);
        check(!can("Answer"));
        legacy.n.actions[0].title = "Decline";
        post(legacy);
        check(!can("Answer") && !can("Decline"));
        legacy.n.actions[0].title = "End call";
        post(legacy);
        state("unknown");
        check(!can("Hangup") && !can("Decline"));
        Bridge.off.add("callActions");
        post(replacement);
        check(!can("Answer") && !can("Decline"));
        check(command("answer",target())!=null);
        Bridge.off.clear();
        PhoneCalls.publish(service);
        check(can("Answer"));
        Bridge.off.add("calls");
        PhoneCalls.publish(service);
        state("idle");
        check(!((Boolean)Link.state.get("enabled")) && PhoneCalls.inCall());
        PhoneCalls.stop();
        check(!PhoneCalls.inCall());
        System.out.println("Legacy dialer labels, call control opt-out, listener shutdown and independent finder checks passed");
    }
}

// Only the platform surfaces used by PhoneCalls. No Android runtime is loaded.
class Build { static class VERSION { static final int SDK_INT=34; } }
class Process { static String myUserHandle(){return "owner";} }
class Context {
    TelecomManager getSystemService(Class<?> type){return new TelecomManager();}
    PackageManager getPackageManager(){return new PackageManager();}
}
class TelecomManager {
    String getDefaultDialerPackage(){return "dialer";}
    String getSystemDialerPackage(){return "system";}
}
class PackageManager {
    static final int SIGNATURE_MATCH=0;
    static String systemSigned;
    int checkSignatures(String a, String b){return a.equals(systemSigned) && b.equals("android") ? SIGNATURE_MATCH : -1;}
}
class Alerts extends Context {
    StatusBarNotification[] events = {};
    boolean unavailable;
    StatusBarNotification[] getActiveNotifications(){
        if (unavailable) throw new IllegalStateException();
        return events;
    }
}
class Link {
    static Map<String,Object> state;
    static boolean connected(){return true;}
    static boolean send(Map<String,Object> value){state=value; return true;}
}
class Bridge {
    static int retries;
    static void retrySnapshot(Context c,String kind){
        if(!"call".equals(kind)) throw new AssertionError();
        retries++;
    }
    static Set<String> off = new HashSet<>();
    static boolean enabled(Context c,String key){return !off.contains(key);}
    static Map<String,Object> message(String kind,Object...fields){
        if (!kind.equals("call")) throw new AssertionError();
        Map<String,Object> out = new HashMap<>();
        for(int i=0;i<fields.length;i+=2) out.put((String)fields[i],fields[i+1]);
        return out;
    }
}
class PendingIntent {
    static class CanceledException extends Exception {}
    int sent, uid=7;
    boolean immutable=true, canceled;
    String pkg="dialer";
    String getCreatorPackage(){return pkg;}
    int getCreatorUid(){return uid;}
    boolean isImmutable(){return immutable;}
    boolean isBroadcast(){return true;}
    boolean isService(){return false;}
    boolean isForegroundService(){return false;}
    void send() throws CanceledException {if (canceled) throw new CanceledException(); sent++;}
}
class StatusBarNotification {
    Notification n = new Notification();
    String pkg="dialer", user="owner";
    long posted=1;
    String key = "private";
    String getKey(){return key;}
    int getUid(){return 7;}
    String getUser(){return user;}
    long getPostTime(){return posted;}
    Notification getNotification(){return n;}
    String getPackageName(){return pkg;}
    String getOpPkg(){return pkg;}
    StatusBarNotification(int type){
        n.extras.put(Notification.EXTRA_CALL_TYPE,type);
        n.actions = type==1 ? new Notification.Action[]{new Notification.Action(),new Notification.Action()} :
                new Notification.Action[]{new Notification.Action()};
        n.extras.put(type==1?Notification.EXTRA_ANSWER_INTENT:Notification.EXTRA_HANG_UP_INTENT,n.actions[0].actionIntent);
        if (type==1) n.extras.put(Notification.EXTRA_DECLINE_INTENT,n.actions[1].actionIntent);
    }
}
class Notification {
    static final int FLAG_GROUP_SUMMARY=1,VISIBILITY_SECRET=-1;
    static final String CATEGORY_CALL="call", EXTRA_CALL_TYPE="type", EXTRA_ANSWER_INTENT="answer",
        EXTRA_DECLINE_INTENT="decline", EXTRA_HANG_UP_INTENT="hangup", EXTRA_CALL_IS_VIDEO="video";
    static class CallStyle { static final int CALL_TYPE_INCOMING=1,CALL_TYPE_ONGOING=2; }
    static class Action {
        PendingIntent actionIntent = new PendingIntent();
        String title="private";
        boolean requiresAuthentication;
        boolean isAuthenticationRequired(){return requiresAuthentication;}
        boolean isContextual(){return false;}
        Object getRemoteInputs(){return null;}
    }
    static class Extras extends HashMap<String,Object> {
        int getInt(String k,int fallback){return (Integer)getOrDefault(k,fallback);}
        boolean getBoolean(String k){return (Boolean)getOrDefault(k,false);}
        Object getParcelable(String key){return get(key);}
    }
    int flags, visibility;
    String category=CATEGORY_CALL;
    Action[] actions;
    Extras extras = new Extras();
}
