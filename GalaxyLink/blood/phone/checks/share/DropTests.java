package local.galaxylink;

import java.io.*;
import java.util.*;
import static local.galaxylink.DropProtocol.*;

/** The production streams and Blood library with synthetic peers. */
class DropTests {
    static String id = UUID.randomUUID().toString();
    static JSONObject start() {
        // An ID is never accepted twice, so a refusal must not come from a used one.
        id = UUID.randomUUID().toString();
        return JSONObject.message("dropStart","id",id,"name","Report.pdf","size",1,"document",true);
    }
    static class Endpoint implements Wire {
        final Queue<JSONObject> input = new ArrayDeque<>();
        final List<JSONObject> sent = new ArrayList<>();
        int offset;
        public void send(byte[] frame){ sent.add(JSONObject.parse(frame)); }
        public byte[] next() {
            if (input.isEmpty()) throw new AssertionError("missing frame");
            JSONObject frame = input.remove();
            if (frame.optString("kind").equals("dropAck")) offset = frame.optInt("offset");
            return frame.line();
        }
    }

    static class Sender extends Endpoint {
        int window;
        int size;
        @Override public void send(byte[] line) {
            super.send(line);
            JSONObject frame = JSONObject.parse(line);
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
    static final int BLE_CHUNK = 4096;
    static String prior = "";
    static JSONObject ack(String id,int offset,boolean done) {
        return JSONObject.message("dropAck","id",id,"offset",offset,"done",done);
    }
    // Slots are Blood's. UniversalDrop takes and frees them around each worker.
    static void reserve() {
        id = UUID.randomUUID().toString();
        assert Core.call(CoreShare.RESERVE,id).flag();
    }
    static void close() { Core.call(CoreShare.DROP_CLOSE,id); }
    static long offer(JSONObject start) {
        Core.Reply r = Core.call(CoreShare.DROP,true,true,start.line());
        assert r.number()==1 && r.text().equals(start.opt("id"));
        r.text();
        return r.number();
    }
    static void refused(JSONObject start) {
        assert Core.call(CoreShare.DROP,true,true,start.line()).number()!=1;
        assert !Core.call(CoreShare.DROP_STATUS).text().contains("%");
    }
    static void incoming(int size) {
        prior = id;
        assert offer(start().put("size",size))==size;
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
        reserve();
        send(sender,id,"Résumé 1.txt",n,true,ble,new ByteArrayInputStream(bytes));
        assert sender.window <= (ble ? 1 : 4) && sender.input.isEmpty() && sender.offset==n;
        close();
        if (n > 4*CHUNK) assert sender.window==(ble?1:4);
        Endpoint receiver = new Endpoint();
        receiver.input.addAll(sender.sent);
        assert offer(receiver.input.remove()) == n;
        ByteArrayOutputStream target = new ByteArrayOutputStream();
        receive(receiver,id,n,ble,target);
        assert receiver.input.isEmpty();
        close();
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
        incoming(1);
        if (id.equals(prior)) throw new AssertionError();
        if (prior.equals(frame.opt("id"))) frame.put("id",id);
        Endpoint receiver = new Endpoint();
        receiver.input.add(frame);
        ByteArrayOutputStream target = new ByteArrayOutputStream();
        fails(() -> receive(receiver,id,1,false,target));
        assert target.size()==0;
        close();
    }
    static JSONObject chunk(String data) { return JSONObject.message("dropChunk","id",id,"offset",0,"data",data); }
    static void invalidAck(java.util.function.Supplier<JSONObject> make) throws Exception {
        reserve();
        JSONObject ack = make.get();
        Endpoint sender = new Endpoint();
        sender.input.add(ack);
        fails(() -> send(sender,id,"one.txt",1,false,false,new ByteArrayInputStream(new byte[]{1})));
        assert sender.sent.size()==1;
        close();
    }
    static String view(String name,String data) throws Exception {
        return viewType(name,new ByteArrayInputStream(data.getBytes("ISO-8859-1")));
    }
    public static void main(String[] args) throws Exception {
        for (boolean ble : new boolean[]{true,false})
            for (int n : new int[]{0,1,4095,4096,4097,32768,32769,300001}) roundtrip(n,ble);
        System.out.println("Bidirectional verified streams, empty files, chunk boundaries and BLE/window limits passed");
        for (String name : new String[]{"","..",".hidden","one\\two","one:two","../escape","x\n.txt",
                "safe.txt.", "safe.pdf ","\u202eexe.pdf","bad\u200bname",
                String.join("",Collections.nCopies(101,"é"))})
            refused(start().put("name",name));
        for (String name : new String[]{"a\u0301.txt","\ud800"}) assert !validName(name);
        assert offer(start().put("size",LIMIT))==LIMIT;
        close();
        for (Object size : new Object[]{-1,"1",1.0,Long.MAX_VALUE,LIMIT+1})
            refused(start().put("size",size));
        refused(start().put("document","true"));
        refused(start().put("extra","field"));
        refused(start().put("id","1-2-3-4-5"));
        System.out.println("Filename, Unicode normalization, identifier and size guards passed");
        for (String value : new String[]{"","x","AA","AB==","AA==\n","AAAA","!@#$"}) invalidChunk(chunk(value));
        invalidChunk(chunk("AA==").put("offset",1));
        invalidChunk(chunk("AA==").put("offset","0"));
        invalidChunk(chunk("AA==").put("id",UUID.randomUUID().toString()));
        incoming(BLE_CHUNK+1);
        Endpoint large = new Endpoint();
        large.input.add(chunk(Base64.getEncoder().encodeToString(new byte[BLE_CHUNK+1])));
        fails(() -> receive(large,id,BLE_CHUNK+1,true,new ByteArrayOutputStream()));
        close();
        incoming(1);
        Endpoint corrupt = new Endpoint();
        corrupt.input.add(chunk("AA=="));
        corrupt.input.add(JSONObject.message("dropEnd","id",id,"sha256","bad"));
        fails(() -> receive(corrupt,id,1,false,new ByteArrayOutputStream()));
        close();
        invalidAck(() -> ack(id,0,true));
        invalidAck(() -> ack(id,1,false));
        invalidAck(() -> ack(UUID.randomUUID().toString(),0,false));
        invalidAck(() -> ack(id,0,false).put("done","false"));
        for (int n : new int[]{2,4}) {
            reserve();
            fails(() -> send(new Sender(),id,"test.bin",3,false,true,new ByteArrayInputStream(new byte[n])));
            close();
        }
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
