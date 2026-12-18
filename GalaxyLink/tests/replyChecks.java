package local.galaxylink;

import java.util.*;
import java.util.function.Consumer;

// Fakes used to exercise the real Alerts -> PhoneReplies -> RemoteInput dispatch path.
class ReplyChecks {
    static Alerts service = new Alerts();
    static final String text = "Thank you ✓";
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static String post(StatusBarNotification n) {
        service.events = new StatusBarNotification[]{n};
        Link.last = new JSONObject();
        service.onNotificationPosted(n);
        return (String)Link.last.get("replyToken");
    }
    static JSONObject frame(String token) {
        return Bridge.message("reply","id", UUID.randomUUID().toString(),"text",text,
                "token",token,"at",System.currentTimeMillis());
    }
    static void dispatch(JSONObject command, String reason) {
        int count=PendingIntent.sent;
        Link.last=null;
        PhoneReplies.receive(service,command);
        if (reason == null) { check(Link.last==null && PendingIntent.sent==count); return; }
        check(Link.last.size()==4 && Link.last.get("kind").equals("replyResult"));
        check(Link.last.get("id").equals(command.get("id")) && reason.equals(Link.last.get("reason")));
        check(Link.last.get("ok").equals("sent".equals(reason)));
        check(PendingIntent.sent==count+("sent".equals(reason)?1:0));
    }
    static void skip(Consumer<StatusBarNotification> change) {
        StatusBarNotification n=new StatusBarNotification();
        change.accept(n);
        check(post(n)==null);
    }
    public static void main(String[] args) {
        service.onListenerConnected();
        StatusBarNotification n=new StatusBarNotification();
        String token=post(n);
        check(UUID.fromString(token).toString().equals(token));
        check(Link.last.size()==5 && Link.last.get("kind").equals("notice"));
        check(!Link.last.toString().contains(n.key) && !Link.last.toString().contains("input-key"));
        check(post(n)==null && Link.last.isEmpty()); // deduplicated
        JSONObject first=frame(token);
        dispatch(first,"sent");
        check(PendingIntent.last==n.action.actionIntent && RemoteInput.getResultsSource(PendingIntent.result)==RemoteInput.SOURCE_FREE_FORM_INPUT);
        Bundle data=RemoteInput.getResultsFromIntent(PendingIntent.result);
        check(text.equals(data.getCharSequence("input-key")) && data.size()==1);
        dispatch(first,"expired");
        dispatch(frame(token),"expired");
        System.out.println("Reply offer, notification deduplication, synthetic RemoteInput delivery and replay checks passed");

        n=new StatusBarNotification();
        token=post(n);
        n.posted++;
        dispatch(frame(token),"expired");
        String changed=post(n);
        check(changed!=null && !changed.equals(token));
        service.onNotificationRemoved(n);
        check("remove".equals(Link.last.get("kind")));
        dispatch(frame(changed),"expired");

        n=new StatusBarNotification();
        token=post(n);
        n.n.extras.putCharSequence("title","A different recipient");
        dispatch(frame(token),"expired");
        n=new StatusBarNotification();
        token=post(n);
        n.action.actionIntent=new PendingIntent();
        dispatch(frame(token),"expired");
        n=new StatusBarNotification();
        token=post(n);
        StatusBarNotification conflicting=new StatusBarNotification();
        conflicting.action.actionIntent=n.action.actionIntent;
        service.events=new StatusBarNotification[]{n,conflicting};
        dispatch(frame(token),"blocked");
        n=new StatusBarNotification();
        token=post(n);
        n.n.visibility=Notification.VISIBILITY_SECRET;
        dispatch(frame(token),"blocked");
        post(n);
        check("remove".equals(Link.last.get("kind")));
        n=new StatusBarNotification();
        token=post(n);
        n.action.actionIntent.canceled=true;
        dispatch(frame(token),"unavailable");
        n=new StatusBarNotification();
        token=post(n);
        service.events=new StatusBarNotification[0];
        dispatch(frame(token),"expired");
        System.out.println("Replacement, removal, ambiguous conversation, hidden and canceled replies rejected");

        skip(e->e.user="work");
        skip(e->e.pkg="banking");
        skip(e->e.n.category="call");
        skip(e->e.n.visibility=Notification.VISIBILITY_SECRET);
        skip(e->e.n.flags=Notification.FLAG_LOCAL_ONLY);
        skip(e->e.n.extras.putCharSequence("text","redacted"));
        skip(e->e.n.extras.remove("title"));
        skip(e->e.action.auth=true);
        skip(e->e.action.contextual=true);
        skip(e->e.action.input=new RemoteInput.Builder("input-key").setAllowFreeFormInput(false)
                .setChoices(new CharSequence[]{"Yes"}).build());
        skip(e->e.action.actionIntent.immutable=true);
        skip(e->e.action.actionIntent.broadcast=false);
        skip(e->e.action.actionIntent.uid=0);
        skip(e->e.action.actionIntent.pkg="another.app");
        skip(e->e.op="another.app");
        skip(e->e.n.actions=new Notification.Action[]{e.action,e.action});
        skip(e->{e.action.semantic=0; e.action.title="Forward";});
        n=new StatusBarNotification(); n.action.semantic=0;
        dispatch(frame(post(n)),"sent");
        System.out.println("App identity, protected action, redaction, free-form, ambiguity and legacy reply checks passed");

        for(String name:new String[]{"sync","alerts","preview","replies"}) {
            token=post(new StatusBarNotification());
            Bridge.off=name;
            PhoneReplies.stateChanged(service);
            dispatch(frame(token),"blocked");
            check(post(new StatusBarNotification())==null);
            Bridge.off="";
            dispatch(frame(token),"expired");
        }
        token=post(new StatusBarNotification());
        Link.session = new Object();
        dispatch(frame(token),"expired");
        token=post(new StatusBarNotification());
        SystemClock.now+=600001;
        dispatch(frame(token),"expired");
        token=post(new StatusBarNotification());
        JSONObject request=frame(token);
        request.put("at",System.currentTimeMillis()-20000);
        dispatch(request,"expired");
        request=frame(token);
        request.put("text",String.join("",Collections.nCopies(1500,"🌐")));
        dispatch(request,"invalid");
        request.put("text"," \n");
        dispatch(request,"invalid");
        request.put("text","\u200b");
        dispatch(request,"invalid");
        request.put("text",text);
        request.put("other","field");
        dispatch(request,"invalid");
        Bridge.continuity=false;
        dispatch(frame(token),null);
        check(post(new StatusBarNotification())==null);
        Bridge.continuity=true;
        token=post(new StatusBarNotification());
        service.onListenerDisconnected();
        dispatch(frame(token),"blocked");
        check(PendingIntent.sent==2);
        System.out.println("Phone settings, handoff, expiry, malformed message, peer version and listener guards passed");
        service.onListenerConnected();
        n=new StatusBarNotification();
        token=post(n);
        Link.session=new Object();
        Bridge.continuity=false;
        PhoneReplies.stateChanged(service);
        Bridge.continuity=true;
        PhoneReplies.stateChanged(service);
        check("replyRefresh".equals(Link.last.get("kind")) && token.equals(Link.last.get("id")));
        String next=(String)Link.last.get("token");
        check(!token.equals(next));
        dispatch(frame(token),"expired");
        dispatch(frame(next),"sent");
        dispatch(frame(next),"expired");
        n=new StatusBarNotification();
        token=post(n);
        n.n.extras.putCharSequence("title","Another conversation");
        Link.session=new Object();
        Link.last=null;
        PhoneReplies.stateChanged(service);
        check(Link.last==null);
        dispatch(frame(token),"expired");
        System.out.println("Route change refreshes only an unchanged conversation and rejects spent or old tokens");
    }
}

class JSONObject extends HashMap<String,Object> {
    Object opt(String field) {return get(field);}
    String optString(String field) {return (String)get(field);}
    long optLong(String field) {return (long)get(field);}
    int length(){return size();}
}
class Build {static class VERSION {static int SDK_INT=34;}}
class Process {static String myUserHandle(){return "owner";}}
class Handler {Handler(Object looper){} void postDelayed(Runnable r,int ms){} void removeCallbacks(Runnable r){}}
class Looper {static Object getMainLooper(){return null;}}
class SystemClock {static long now; static long elapsedRealtime(){return now;}}
class Context {
    String getPackageName(){return "local.galaxylink";}
    Context getPackageManager(){return this;}
    String getApplicationInfo(String name,int flags){return name;}
    String getApplicationLabel(String name){return "Messages";}
}
class NotificationListenerService extends Context {
    StatusBarNotification[] events={};
    StatusBarNotification[] getActiveNotifications(){return events;}
    final List<String> canceled=new ArrayList<>();
    void cancelNotification(String key){canceled.add(key);}
    void onDestroy(){}
}
class Bridge {
    static boolean continuity=true,listening,v2;
    static String off="";
    static void start(Context c){}
    static void listenerChanged(Context c){stateChanged(c);}
    static void retrySnapshot(Context c,String kind){}
    static void stateChanged(Context c){PhoneReplies.stateChanged(c);PhoneDismiss.stateChanged(c);}
    static boolean enabled(Context c,String name){return !name.equals(off);}
    static String digest(String s){return Integer.toHexString(s.hashCode());}
    static boolean allowed(String s){return !s.contains("redacted");}
    static JSONObject message(String kind,Object...fields){
        JSONObject m=new JSONObject();m.put("kind",kind);
        for(int i=0;i<fields.length;i+=2) if(fields[i+1]!=null) m.put((String)fields[i],fields[i+1]);
        return m;
    }
}
class Link {
    static Object session = new Object();
    static Object sessionKey(){return session;}
    static JSONObject last;
    static boolean connected(){return session!=null;}
    static boolean send(JSONObject m){if(!connected())return false; last=m;return true;}
}
class PhoneMedia {static void start(Alerts a){} static void stop(){}}
class PhoneFinder {static void stop(Context c){}}
class PhoneCalls {
    static void start(Alerts a){}
    static void stop(){}
    static void posted(StatusBarNotification n){}
    static void removed(StatusBarNotification n){}
}
class PendingIntent {
    static class CanceledException extends Exception {}
    static int sent;
    static Intent result;
    static PendingIntent last;
    String pkg="chat";
    int uid=7;
    boolean canceled,immutable,broadcast=true;
    String getCreatorPackage(){return pkg;}
    int getCreatorUid(){return uid;}
    boolean isImmutable(){return immutable;}
    boolean isBroadcast(){return broadcast;}
    boolean isService(){return false;}
    boolean isForegroundService(){return false;}
    void send(Context c,int code,Intent i) throws CanceledException {
        if(canceled)throw new CanceledException();
        last=this;result=i;sent++;
    }
}
class Notification {
    static final int FLAG_GROUP_SUMMARY=1,FLAG_FOREGROUND_SERVICE=2,FLAG_LOCAL_ONLY=4,VISIBILITY_SECRET=-1;
    static final String EXTRA_TITLE="title", EXTRA_TEXT="text", CATEGORY_CALL="call";
    static class Action {
        static final int SEMANTIC_ACTION_REPLY=1,SEMANTIC_ACTION_NONE=0;
        boolean auth,contextual;
        RemoteInput input=new RemoteInput.Builder("input-key").build();
        String title="Reply";
        PendingIntent actionIntent=new PendingIntent();
        int semantic=1;
        boolean isAuthenticationRequired(){return auth;}
        boolean isContextual(){return contextual;}
        int getSemanticAction(){return semantic;}
        RemoteInput[] getRemoteInputs(){return new RemoteInput[]{input};}
    }
    int flags,visibility;
    long when;
    String category="msg";
    Bundle extras=new Bundle();
    Action[] actions={new Action()};
}
class StatusBarNotification {
    Notification n=new Notification();
    Notification.Action action=n.actions[0];
    String pkg="chat", user="owner", op="chat", key=UUID.randomUUID().toString();
    long posted=100;
    boolean clearable=true;
    boolean isClearable(){return clearable;}
    StatusBarNotification(){n.extras.putCharSequence("title","Sample conversation");n.extras.putCharSequence("text","Hello");}
    String getKey(){return key;}
    int getUid(){return 7;}
    String getUser(){return user;}
    String getPackageName(){return pkg;}
    String getOpPkg(){return op;}
    long getPostTime(){return posted;}
    Notification getNotification(){return n;}
    boolean isOngoing(){return false;}
}
