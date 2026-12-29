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
    static boolean result(String id,String reason) { return Link.send(Core.call(CoreShare.PHOTO_RESULT,id,reason).bytes()); }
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
        try { transfer(); System.exit(0); }
        catch (Throwable failure) { failure.printStackTrace(); System.exit(1); }
    }
}
