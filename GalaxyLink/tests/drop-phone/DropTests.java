package local.galaxylink;

import java.io.*;
import java.util.*;
import static local.galaxylink.DropProtocol.*;

// Only JSON object construction/access is stubbed. Use the real wire protocol and real streams.
class JSONObject {
    final Map<String,Object> map = new HashMap<>();
    int length() { return map.size(); }
    Object opt(String k) { return map.get(k); }
    boolean optBoolean(String k) { return Boolean.TRUE.equals(opt(k)); }
    String optString(String k) { return String.valueOf(opt(k)); }
    JSONObject put(String k, Object v) { map.put(k,v); return this; }
}
class Bridge {
    static boolean continuity = true, handoff = true;
    static boolean enabled(Context c,String key) { return !key.equals("handoff") || handoff; }
    static boolean unlocked(Context c) { return true; }
    static JSONObject message(String kind,Object... args) {
        JSONObject obj = new JSONObject().put("kind",kind);
        for (int i=0; i<args.length; i+=2) obj.put((String)args[i],args[i+1]);
        return obj;
    }
}

class DropTests {
    static String id = UUID.randomUUID().toString();
    static JSONObject start() {
        return Bridge.message("dropStart","id",id,"name","Report.pdf","size",1,"document",true);
    }
    static class Endpoint implements Wire {
        final Queue<JSONObject> input = new ArrayDeque<>();
        final List<JSONObject> sent = new ArrayList<>();
        int offset;
        public void send(JSONObject frame){ sent.add(frame); }
        public JSONObject next() {
            if (input.isEmpty()) throw new AssertionError("missing frame");
            return input.remove();
        }
        public void progress(int value) { assert value >= offset; offset = value; }
    }

    static class Sender extends Endpoint {
        int window;
        int size;
        @Override public void send(JSONObject frame) {
            super.send(frame);
            switch(frame.optString("kind")){
                case "dropStart":
                    assert input.isEmpty();
                    input.add(ack(id,0,false));
                    break;
                case "dropChunk":
                    assert (int)frame.opt("offset")==size;
                    size += Base64.getDecoder().decode(frame.optString("data")).length;
                    input.add(ack(id,size,false));
                    window = Math.max(window,input.size());
                    break;
                case "dropEnd":
                    assert input.isEmpty();
                    input.add(ack(id,size,true));
                    break;
                default: throw new AssertionError();
            }
        }
    }
    interface Attempt { void run() throws Exception; }
    static void fails(Attempt a) throws Exception {
        try { a.run(); throw new AssertionError("Unexpected acceptance"); }
        catch (Failure expected) {}
    }
    static void roundtrip(int n, boolean ble) throws Exception {
        byte[] bytes = new byte[n];
        new Random(41).nextBytes(bytes);
        Sender sender = new Sender();
        send(sender,id,"Résumé 1.txt",n,true,ble,new ByteArrayInputStream(bytes));
        assert sender.window <= (ble ? 1 : 4) && sender.input.isEmpty() && sender.offset==n;
        if (n > 4*CHUNK) assert sender.window==(ble?1:4);
        Endpoint receiver = new Endpoint();
        receiver.input.addAll(sender.sent);
        assert startSize(receiver.next()) == n;
        ByteArrayOutputStream target = new ByteArrayOutputStream();
        receive(receiver,id,n,ble,target);
        assert receiver.offset==n && receiver.input.isEmpty();
        assert Arrays.equals(bytes,target.toByteArray());
        assert receiver.sent.size()==sender.sent.size()-1;
        int i=0;
        for (JSONObject ack : receiver.sent) {
            assert ack.optString("kind").equals("dropAck") && id.equals(ack.opt("id"));
            assert ack.opt("done").equals(false) && ack.opt("offset").equals(Math.min(n,i*(ble?BLE_CHUNK:CHUNK)));
            i++;
        }
    }

    static void invalidChunk(JSONObject frame) throws Exception {
        Endpoint receiver = new Endpoint();
        receiver.input.add(frame);
        ByteArrayOutputStream target = new ByteArrayOutputStream();
        fails(() -> receive(receiver,id,1,false,target));
        assert target.size()==0;
    }
    static JSONObject chunk(String data) { return Bridge.message("dropChunk","id",id,"offset",0,"data",data); }
    static void invalidAck(JSONObject ack) throws Exception {
        Endpoint sender = new Endpoint();
        sender.input.add(ack);
        fails(() -> send(sender,id,"one.txt",1,false,false,new ByteArrayInputStream(new byte[]{1})));
        assert sender.sent.size()==1;
    }
    static String view(String name,String data) throws Exception {
        return viewType(name,new ByteArrayInputStream(data.getBytes("ISO-8859-1")));
    }
    public static void main(String[] args) throws Exception {
        for (boolean ble : new boolean[]{true,false})
            for (int n : new int[]{0,1,4095,4096,4097,32768,32769,300001}) roundtrip(n,ble);
        System.out.println("Bidirectional verified streams, empty files, chunk boundaries and BLE/window limits passed");
        for (String name : new String[]{"","..",".hidden","one\\two","one:two","../escape","x\n.txt",
                "safe.txt.", "safe.pdf ","\u202eexe.pdf","bad\u200bname","a\u0301.txt","\ud800",
                String.join("",Collections.nCopies(101,"é"))})
            fails(() -> startSize(start().put("name",name)));
        assert startSize(start().put("size",LIMIT))==LIMIT;
        for (Object size : new Object[]{-1,"1",1.0,Long.MAX_VALUE,LIMIT+1})
            fails(() -> startSize(start().put("size",size)));
        fails(() -> startSize(start().put("document","true")));
        fails(() -> startSize(start().put("extra","field")));
        fails(() -> startSize(start().put("id","1-2-3-4-5")));
        System.out.println("Filename, Unicode normalization, identifier and size guards passed");
        for (String value : new String[]{"","x","AA","AB==","AA==\n","AAAA","!@#$"}) invalidChunk(chunk(value));
        invalidChunk(chunk("AA==").put("offset",1));
        invalidChunk(chunk("AA==").put("offset","0"));
        invalidChunk(chunk("AA==").put("id",UUID.randomUUID().toString()));
        Endpoint large = new Endpoint();
        large.input.add(chunk(Base64.getEncoder().encodeToString(new byte[BLE_CHUNK+1])));
        fails(() -> receive(large,id,BLE_CHUNK+1,true,new ByteArrayOutputStream()));
        Endpoint corrupt = new Endpoint();
        corrupt.input.add(chunk("AA=="));
        corrupt.input.add(Bridge.message("dropEnd","id",id,"sha256","bad"));
        fails(() -> receive(corrupt,id,1,false,new ByteArrayOutputStream()));
        invalidAck(ack(id,0,true));
        invalidAck(ack(id,1,false));
        invalidAck(ack(UUID.randomUUID().toString(),0,false));
        invalidAck(ack(id,0,false).put("done","false"));
        for (int n : new int[]{2,4}) fails(() -> send(new Sender(),id,"test.bin",3,false,true,new ByteArrayInputStream(new byte[n])));
        System.out.println("Corrupt bytes, invalid offsets, stale acknowledgments and changed source rejection passed");
        assert "application/pdf".equals(view("test.PDF","%PDF-1.5"));
        assert "text/plain".equals(view("test.txt","text"));
        assert "image/jpeg".equals(view("test.jpeg","\u00ff\u00d8\u00ff"));
        assert "image/png".equals(view("test.png","\u0089PNG\r\n\u001a\n"));
        assert "image/webp".equals(view("test.webp","RIFF0000WEBP"));
        assert view("test.pdf","MZ...")==null && view("test.txt","a\0b")==null;
        assert view("test.txt","\u00ff")==null && view("test.apk","%PDF-")==null;
        System.out.println("Document viewer checks and unknown-type fallback passed");
    }
}
