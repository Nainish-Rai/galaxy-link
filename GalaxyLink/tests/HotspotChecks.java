package local.galaxylink;

import java.util.UUID;

public final class HotspotChecks {
    static void verify(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        HotspotRequest request = new HotspotRequest();
        String id = UUID.randomUUID().toString();
        String other = UUID.randomUUID().toString();
        Object first = new Object(), replacement = new Object();
        long now = 2000000L;
        verify("expired".equals(request.accept(id,now-20001,now,1,first)));
        verify("expired".equals(request.accept(id,now+5001,now,1,first)));
        verify("expired".equals(request.accept("invalid",now,now,1,first)));
        verify("expired".equals(request.accept(id,now,now,1,null)));
        verify("waiting".equals(request.accept(id,now,now,1,first)));
        verify("expired".equals(request.accept(id,now,now,1,first)));
        verify("busy".equals(request.accept(other,now,now,2,first)));
        verify(!request.consume(other,3,first));
        verify(!request.consume(id,3,replacement));
        verify(request.consume(id,3,first));
        verify(!request.consume(id,3,first));
        verify("expired".equals(request.accept(id,now,now,4,first)));
        verify("waiting".equals(request.accept(other,now,now,40000,first)));
        verify(request.active(129999,first).equals(other));
        verify(request.active(130000,first)==null);
        verify(request.clearIfInvalid(130000,first));
        verify("waiting".equals(request.accept(id,now,now,140000,first)));
        verify(request.clearIfInvalid(140001,replacement));
        verify(!request.consume(id,140002,first));
        System.out.println("Phone hotspot request freshness, replay, expiry and peer-session checks passed");
    }
}
