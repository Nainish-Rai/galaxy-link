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
    // Stand in for a local tap on the Galaxy and use generated pixels only.
    private void companion(boolean ble, boolean wifi) throws Exception {
        String token = UUID.randomUUID().toString();
        String notice = java.util.Base64.getEncoder().encodeToString(new byte[32]);
        send(Bridge.message("notice","id",notice,"title","Synthetic","body","Sample",
                "family","slack","dismissToken",token));
        JSONObject dismiss = next();
        check("dismiss".equals(dismiss.getString("kind")) && token.equals(dismiss.getString("token")));
        send(Bridge.message("dismissResult","id",dismiss.getString("id"),"ok",true));

        HotspotRequest hotspot = new HotspotRequest();
        JSONObject request = next();
        String id = request.getString("id");
        check("hotspot".equals(request.getString("kind")));
        check("waiting".equals(hotspot.accept(id,request.getLong("at"),System.currentTimeMillis(),0,this)));
        send(Bridge.message("hotspotResult","id",id,"reason","waiting"));
        check(hotspot.consume(id,1,this));
        send(Bridge.message("hotspotResult","id",id,"reason","opened"));

        PhotoRequests<byte[]> requests = new PhotoRequests<>();
        JSONObject recent = next();
        String album = recent.getString("id");
        check("photoRequest".equals(recent.getString("kind")) && "recent".equals(recent.getString("action")));
        check(requests.accept(album,"recent",recent.getString("token"),recent.getLong("at"),System.currentTimeMillis(),2));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(64,48,java.awt.image.BufferedImage.TYPE_INT_RGB);
        check(javax.imageio.ImageIO.write(image,"jpeg",output));
        byte[] jpeg = output.toByteArray();
        String choice = UUID.randomUUID().toString();
        requests.publish(this,3,java.util.Collections.singletonMap(choice,jpeg));
        send(Bridge.message("photoThumb","id",album,"token",choice,"data",java.util.Base64.getEncoder().encodeToString(jpeg)));
        send(Bridge.message("photoResult","id",album,"reason","ready"));

        JSONObject download = next();
        String transfer = download.getString("id");
        check("photoRequest".equals(download.getString("kind")) && "download".equals(download.getString("action")));
        check(requests.accept(transfer,"download",download.getString("token"),download.getLong("at"),System.currentTimeMillis(),4));
        byte[] original = requests.take(download.getString("token"),this,5);
        check(original == jpeg && requests.take(choice,this,6) == null);
        send(Bridge.message("photoResult","id",transfer,"reason","sending"));
        DropProtocol.send(this,transfer,"Synthetic.jpg",original.length,false,ble,new ByteArrayInputStream(original));
        if (!wifi) return;
        JSONObject start = next();
        String stream = start.getString("id");
        check("webcam".equals(start.getString("kind")) && "start".equals(start.getString("action"))
                && start.getInt("seq") == 0);
        send(Bridge.message("webcamState","id",stream,"state","waiting"));
        send(Bridge.message("webcamState","id",stream,"state","live"));
        send(Bridge.message("webcamFrame","id",stream,"seq",1,"data",java.util.Base64.getEncoder().encodeToString(jpeg)));
        JSONObject ack = next();
        check("webcam".equals(ack.getString("kind")) && stream.equals(ack.getString("id"))
                && "ack".equals(ack.getString("action")) && ack.getInt("seq") == 1);
        send(Bridge.message("webcamState","id",stream,"state","stopped"));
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
        phone.companion(ble,"wifi".equals(args[0]));
    }
}
