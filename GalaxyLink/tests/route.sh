#!/bin/bash
# Run the same selection logic as Android, including reordered callbacks on all three sockets.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/routing.XXXXXX")
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
cat > "$out/Link.java" <<'JAVA'
import java.util.concurrent.ArrayBlockingQueue;
class Link {
    static Link active = new Link();
    private volatile Channel selected;
    private final Object bluetooth = new Object();
    private boolean nearby = true;
    private final BlePipe radio = new BlePipe();
    private class BlePipe {
        boolean standby;
        void setStandby(Object socket, boolean value) {
            if (socket != bluetooth) throw new AssertionError("Wrong BLE pipe");
            standby = value;
        }
    }
JAVA
sed -n '/private volatile boolean hadWiFi;/,/^    private void session(/p' android/src/local/galaxylink/Link.java | sed '/MAIN.post/d; /private void session(/d' >> "$out/Link.java"
cat >> "$out/Link.java" <<'JAVA'
    public static void main(String[] args) {
        Channel wifi=new Channel(Medium.WIFI), ble=new Channel(Medium.BLE), replacement=new Channel(Medium.BLE);
        active.route(wifi,true);
        active.route(ble,true);
        if (!active.radio.standby) throw new AssertionError("BLE not in standby with Wi-Fi");
        active.route(ble,false);
        if(active.selected!=wifi) throw new AssertionError("Late standby message lost Wi-Fi");
        active.route(ble,true);
        ble.probe(true,true,"test-address");
        if(supportsContinuity() || supportsV2()) throw new AssertionError("Standby negotiation leaked to Wi-Fi");
        active.route(wifi,false);
        if(active.selected!=ble) throw new AssertionError("Bluetooth must take over");
        if (active.radio.standby) throw new AssertionError("BLE remained in standby after promotion");
        if(!supportsContinuity() || !supportsV2() || !"test-address".equals(pairingAddress()))
            throw new AssertionError("Probe lost during promotion");
        active.route(replacement,true);
        if(supportsContinuity() || supportsV2() || !pairingAddress().isEmpty())
            throw new AssertionError("Replacement inherited old handshake");
        replacement.probe(true,null,null);
        if (!supportsContinuity() || supportsV2()) throw new AssertionError("Legacy macOS peer");
        replacement.probe(true,true,null);
        if (!supportsV2()) throw new AssertionError("New handshake was ignored");
        replacement.probe(false,true,null);
        if (supportsV2()) throw new AssertionError("V2 requires continuity");
        active.route(ble,false);
        if(active.selected!=replacement) throw new AssertionError("Old disconnect dropped current session");
        active.route(wifi,true);
        if(active.selected!=wifi) throw new AssertionError("Restored Wi-Fi must take over");
        active.route(replacement,false);
        active.route(wifi,false);
        if(active.selected!=null) throw new AssertionError("Both offline");
        Channel cellular = new Channel(Medium.MOBILE), cellular2 = new Channel(Medium.MOBILE);
        active.route(cellular,true);
        if(active.selected!=cellular) throw new AssertionError("Mobile data must work without local routes");
        active.route(ble,true);
        active.route(cellular,true);
        if(active.selected!=ble) throw new AssertionError("Late mobile promotion displaced Bluetooth");
        active.route(wifi,true);
        active.route(ble,false);
        active.route(cellular,false);
        if(active.selected!=wifi) throw new AssertionError("Local precedence lost after mobile teardown");
        active.route(cellular,true);
        active.route(wifi,false);
        if(active.selected!=cellular) throw new AssertionError("Mobile data must take over");
        active.route(cellular2,true);
        active.route(cellular,false);
        if(active.selected!=cellular2) throw new AssertionError("Old mobile disconnect cleared new route");
        active.route(cellular2,false);
        if(active.selected!=null) throw new AssertionError("All routes offline");
        System.out.println("Android selection and reordered route messages passed");
    }
}
JAVA
java "$out/Link.java"
