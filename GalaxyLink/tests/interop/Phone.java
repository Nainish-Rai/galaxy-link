package local.galaxylink;

import java.io.*;
import java.util.UUID;
import org.json.*;

final class Bridge {
    static JSONObject message(String kind,Object... fields) {
        try {
            JSONObject o = new JSONObject().put("kind",kind);
            for(int i=0;i<fields.length;i+=2) o.put((String)fields[i],fields[i+1]);
            return o;
        } catch(JSONException e) { throw new AssertionError(e); }
    }
}

// Use the production Android transfer protocol. Stand in only for the device's
// content provider, connection and user-selected file.
public final class Phone implements DropProtocol.Wire {
    final BufferedReader in = new BufferedReader(new InputStreamReader(System.in,"UTF-8"));
    Phone() throws IOException {}
    public void send(JSONObject message) { System.out.println(message); }
    public void progress(int offset) {}
    public JSONObject next() throws IOException {
        try { return new JSONObject(in.readLine()); }
        catch(JSONException e) { throw new IOException(e); }
    }
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Invalid sharing frame");
    }
    private void handoffAndReply() throws Exception {
        JSONObject page = next();
        String id = page.getString("id"), url = page.getString("url");
        long now = System.currentTimeMillis();
        HandoffLink.Inbox inbox = new HandoffLink.Inbox();
        check("handoff".equals(page.getString("kind")) && inbox.accept(id,url,page.getLong("at"),now,0));
        check("https://example.invalid/page?q=one%20two&x=3#section".equals(inbox.current(id,1).url));
        send(Bridge.message("handoffResult","id",id,"ok",true));
        String back = UUID.randomUUID().toString();
        send(Bridge.message("handoff","id",back,"url",url,"at",now));
        JSONObject accepted = next();
        check("handoffResult".equals(accepted.getString("kind")) &&
                back.equals(accepted.getString("id")) && accepted.getBoolean("ok"));

        // Only a synthetic notification and in-memory sink. The Android action
        // checks are tested separately with a stand-in for PendingIntent.
        String token = UUID.randomUUID().toString();
        send(Bridge.message("notice","id","AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "title","Synthetic","body","Sample","replyToken",token));
        JSONObject reply = next();
        check("reply".equals(reply.getString("kind")) && token.equals(reply.getString("token"))
                && "Acknowledged ✓".equals(reply.getString("text")));
        send(Bridge.message("replyResult","id",reply.getString("id"),"ok",true,"reason","sent"));
    }
    public static void main(String[] args) throws Exception {
        Phone phone = new Phone();
        boolean ble = "bluetooth".equals(args[0]);
        JSONObject start = phone.next();
        int size = DropProtocol.startSize(start);
        String id = start.getString("id");
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        DropProtocol.receive(phone,id,size,ble,sink);
        phone.send(DropProtocol.ack(id,size,true));
        DropProtocol.send(phone,UUID.randomUUID().toString(),start.getString("name"),size,
                start.getBoolean("document"),ble,new ByteArrayInputStream(sink.toByteArray()));
        phone.handoffAndReply();
    }
}
