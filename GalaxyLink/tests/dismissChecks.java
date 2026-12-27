package local.galaxylink;

import java.util.UUID;
import java.util.function.Consumer;
import static local.galaxylink.ReplyChecks.*;

// The listener and cancelNotification sink are always synthetic.
class DismissChecks {
    static String mirror(StatusBarNotification n) {
        post(n);
        return (String)Link.last.get("dismissToken");
    }
    static JSONObject command(String token) {
        return Bridge.message("dismiss","id",UUID.randomUUID().toString(),
                "token",token,"at",System.currentTimeMillis());
    }
    static void dismiss(JSONObject frame, String expectedKey) {
        int count=service.canceled.size();
        Link.last=null;
        PhoneDismiss.receive(service,frame);
        check(Link.last.size()==3 && Link.last.get("kind").equals("dismissResult"));
        check(Link.last.get("id").equals(frame.get("id")) && Link.last.get("ok").equals(expectedKey!=null));
        if (expectedKey!=null) {
            check(service.canceled.size()==count+1 && service.canceled.get(count).equals(expectedKey));
        } else check(service.canceled.size()==count);
    }
    static void block(Consumer<StatusBarNotification> update) {
        StatusBarNotification n=new StatusBarNotification();
        String token=mirror(n);
        check(token!=null);
        update.accept(n);
        dismiss(command(token),null);
    }
    public static void main(String[] args) {
        service.onListenerConnected();
        StatusBarNotification n=new StatusBarNotification();
        n.pkg=n.op="com.whatsapp";
        check(mirror(n)==null && !Link.last.containsKey("family"));
        Bridge.v2=true;
        for (String[] pair:new String[][]{{"com.whatsapp","whatsapp"},{"com.Slack","slack"},{"com.google.android.gm","gmail"}}) {
            n=new StatusBarNotification();
            n.pkg=n.op=pair[0];
            check(mirror(n)!=null && pair[1].equals(Link.last.get("family")));
            check(!Link.last.toString().contains(n.key) && !Link.last.toString().contains(n.pkg));
        }
        n=new StatusBarNotification();
        n.pkg=n.op="com.Slack.other";
        n.clearable=false;
        check(mirror(n)==null && !Link.last.containsKey("family"));
        n=new StatusBarNotification();
        n.n.flags=Notification.FLAG_LOCAL_ONLY;
        check(mirror(n)==null);
        n=new StatusBarNotification();
        String token=mirror(n);
        check(Link.last.size()==6 && !token.equals(Link.last.get("replyToken")));
        check(mirror(n)==null && Link.last.isEmpty());
        JSONObject first=command(token);
        dismiss(first,n.key);
        dismiss(first,null);
        dismiss(command(token),null);
        service.onNotificationRemoved(n);
        check("remove".equals(Link.last.get("kind")));
        System.out.println("Phone family allowlist, 1.x negotiation, one-shot dismissal and ordinary retraction passed");

        block(event->event.user="work");
        block(event->event.posted++);
        block(event->event.n.when++);
        block(event->event.pkg="other");
        block(event->event.clearable=false);
        block(event->event.n.extras.putCharSequence("title","A replacement"));
        n=new StatusBarNotification();
        n.n.extras.remove("title");
        token=mirror(n);
        check(token!=null);
        n.n.extras.putCharSequence("title","null");
        dismiss(command(token),null);
        block(event->event.n.visibility=Notification.VISIBILITY_SECRET);
        block(event->event.n.flags=Notification.FLAG_GROUP_SUMMARY);
        block(event->event.n.category="call");
        block(event->service.events=new StatusBarNotification[]{event,event});
        block(event->service.events=new StatusBarNotification[0]);
        block(event->service.onNotificationRemoved(event));
        block(event->SystemClock.now+=86400001L);
        Bridge.off="preview";
        block(event->event.n.extras.putCharSequence("text","New hidden text"));
        Bridge.off="";
        for(String key:new String[]{"sync","alerts","dismiss"}) {
            token=mirror(new StatusBarNotification());
            Bridge.off=key;
            PhoneDismiss.stateChanged(service);
            dismiss(command(token),null);
            check(mirror(new StatusBarNotification())==null);
            Bridge.off="";
            dismiss(command(token),null);
        }
        n=new StatusBarNotification();
        token=mirror(n);
        JSONObject bad=command(token);
        bad.put("at",System.currentTimeMillis()-20000);
        dismiss(bad,null);
        bad=command(token);
        bad.put("extra","field");
        dismiss(bad,null);
        JSONObject replay=command(token);
        dismiss(replay,n.key);
        n=new StatusBarNotification();
        token=mirror(n);
        bad=command(token);
        bad.put("id",replay.get("id"));
        dismiss(bad,null);
        dismiss(command(token),n.key);
        System.out.println("Phone rejects stale, replaced, protected, ambiguous, replayed and disabled dismissals");

        n=new StatusBarNotification();
        token=mirror(n);
        Link.session=new Object();
        Link.last=null;
        PhoneDismiss.stateChanged(service);
        check("dismissRefresh".equals(Link.last.get("kind")) && token.equals(Link.last.get("id")));
        String next=(String)Link.last.get("token");
        check(!next.equals(token));
        dismiss(command(token),null);
        dismiss(command(next),n.key);
        n=new StatusBarNotification();
        token=mirror(n);
        n.posted++;
        Link.session=new Object();
        Link.last=null;
        PhoneDismiss.stateChanged(service);
        check(Link.last==null);
        dismiss(command(token),null);
        n=new StatusBarNotification();
        token=mirror(n);
        Link.session=null;
        Link.last=null;
        service.onNotificationRemoved(n);
        check(Link.last==null);
        Link.session=new Object();
        PhoneDismiss.stateChanged(service);
        check("remove".equals(Link.last.get("kind")) && Bridge.digest(n.key).equals(Link.last.get("id")));
        dismiss(command(token),null);
        token=mirror(new StatusBarNotification());
        service.onListenerDisconnected();
        dismiss(command(token),null);
        check(PendingIntent.sent==0);
        System.out.println("Phone dismissal token refresh, route recovery and listener shutdown passed");
    }
}
