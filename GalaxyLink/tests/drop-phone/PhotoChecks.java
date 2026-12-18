package local.galaxylink;

import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static local.galaxylink.StoreChecks.*;
import static local.galaxylink.UniversalDrop.*;

/** An inert image provider for the host-side production transfer worker. */
class PhonePhotos {
    static String canceled;
    static void stopRequest(String id,String reason){canceled=id;}
    static final class Source {
        final Uri uri=new Uri();
        int size=3;
        String name="Test.jpg";
        boolean current=true, missing=false;
        AtomicInteger released=new AtomicInteger();
        boolean current(){ return current; }
        InputStream open() throws IOException {
            if (missing) throw new IOException();
            return new ByteArrayInputStream(new byte[]{1,2,3});
        }
        void release() { released.incrementAndGet(); }
    }
}

class PhotoChecks {
    static String uuid(){return UUID.randomUUID().toString();}
    static void tokens() {
        PhotoRequests<String> requests=new PhotoRequests<>();
        String review=uuid(), token=uuid();
        long now=100000L;
        assert requests.accept(review,"recent","",now,now,1);
        assert !requests.accept(review,"camera","",now,now,2);
        assert !requests.accept("1-2-3-4-5","recent","",now,now,2);
        assert !requests.accept(uuid(),"camera",token,now,now,2);
        assert !requests.accept(uuid(),"recent","",now+5001,now,2);
        assert !requests.accept(uuid(),"camera","",now-30001,now,2);
        assert !requests.accept(uuid(),"download","",now,now,2);
        assert !requests.accept(uuid(),"download","/etc/confidential",now,now,2);
        assert !requests.accept(uuid(),"none","",now,now,2);
        assert requests.accept(uuid(),"download",token,now,now,2);
        assert requests.accept(uuid(),"camera","",now,now,2);
        assert !requests.accept(review,"camera","",now,now,36000);
        assert requests.accept(review,"camera","",now,now,36001);

        Object session=new Object();
        Map<String,String> album=new HashMap<>();
        album.put(token,"image");
        requests.publish(session,1,album);
        assert requests.take(uuid(),session,2)==null;
        assert requests.take(token,session,2).equals("image");
        assert requests.take(token,session,2)==null;
        requests.publish(session,1,album);
        assert requests.take(token,new Object(),2)==null;
        assert requests.take(token,session,2)==null;
        requests.publish(session,1,album);
        assert requests.take(token,session,300001)==null;
        requests.publish(session,1,album);
        assert requests.take(token,session,300000).equals("image");
        while (album.size()<12) album.put(uuid(),"another");
        requests.publish(session,1,album);
        assert requests.take(token,session,1).equals("image");
        album.put(uuid(),"one too many");
        requests.publish(session,1,album);
        assert requests.take(token,session,1)==null;
        System.out.println("Photo freshness, exact IDs, replay, 12-photo bound, route loss and single-use grant expiry passed");
    }
    static void transfer() throws Exception {
        id=uuid();
        post("dropCancel","reason","canceled");
        assert id.equals(PhonePhotos.canceled);
        id=uuid();
        post("dropCancel","reason","timeout","extra",true);
        assert !id.equals(PhonePhotos.canceled);
        PhonePhotos.Source source=new PhonePhotos.Source();
        assert !startPhoto(app,"invalid-id",source);
        source.current=false;
        assert !startPhoto(app,id,source);
        source.current=true;
        source.size=DropProtocol.LIMIT+1;
        assert !startPhoto(app,id,source);
        source.size=3;
        source.name="../outside.jpg";
        assert !startPhoto(app,id,source);
        source.name="Sample.jpg";
        assert Link.frames.isEmpty();
        assert startPhoto(app,id,source);
        assert !startPhoto(app,uuid(),source);
        assert expect("photoResult").optString("reason").equals("sending");
        JSONObject start=expect("dropStart");
        assert start.optString("name").equals(source.name) && !start.optBoolean("document");
        post("dropAck","offset",0,"done",false);
        JSONObject chunk=expect("dropChunk");
        assert chunk.optString("data").equals("AQID");
        post("dropAck","offset",3,"done",false);
        expect("dropEnd");
        post("dropAck","offset",3,"done",true);
        waitFor(()->!sending());
        assert source.released.get()==1 && Link.frames.isEmpty();
        for(String reason:new String[]{"permission","route","canceled","missing"}) {
            id=uuid();
            source=new PhonePhotos.Source();
            source.missing=reason.equals("missing");
            assert startPhoto(app,id,source);
            expect("photoResult");
            if (source.missing) {
                expect("dropCancel");
                assert expect("photoResult").optString("reason").equals("failed");
            } else {
                expect("dropStart");
                if (reason.equals("permission")) source.current=false;
                else if (reason.equals("route")) Link.generation++;
                else cancel();
                stateChanged(app);
                if (!reason.equals("route")) expect("dropCancel");
            }
            waitFor(()->!sending());
            assert source.released.get()==1 && Link.frames.isEmpty();
        }
        System.out.println("Request-bound transfer, original bytes, generated paths, cancellation and cleanup checks passed");
    }
    public static void main(String[] args) {
        try { tokens(); transfer(); System.exit(0); }
        catch (Throwable failure) { failure.printStackTrace(); System.exit(1); }
    }
}
