package local.galaxylink;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/** `link.sh` pastes the production channel, route and session code over the marker. */
class Link {
    static Link active = new Link();
    private volatile Channel selected;
    private final Object bluetooth = new Object();
    private boolean nearby = true;
    private final BlePipe radio = new BlePipe();
    private class BlePipe {
        boolean standby;
        void readSignal(java.util.function.IntConsumer result) {}
        void setStandby(Object socket, boolean value) {
            check(socket == bluetooth, "Wrong BLE pipe");
            standby = value;
        }
    }
    //PRODUCTION
    static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static void on(Channel c, boolean enabled, Channel expected, String message) {
        active.route(c, enabled);
        check(active.selected == expected && sessionKey() == expected && session() == (expected == null ? 0 : expected.id), message);
    }
    public static void main(String[] args) {
        Channel wifi = new Channel(Medium.WIFI), ble = new Channel(Medium.BLE), replacement = new Channel(Medium.BLE);
        on(wifi, true, wifi, "Wi-Fi");
        on(ble, true, wifi, "Wi-Fi first");
        check(active.radio.standby, "BLE not in standby with Wi-Fi");
        on(ble, false, wifi, "Late standby message lost Wi-Fi");
        on(ble, true, wifi, "Wi-Fi first");
        ble.probe(1, 1, "test-address");
        check(!supportsContinuity() && !supportsV2(), "Standby negotiation leaked to Wi-Fi");
        on(wifi, false, ble, "Bluetooth must take over");
        check(!active.radio.standby, "BLE remained in standby after promotion");
        check(supportsContinuity() && supportsV2() && "test-address".equals(pairingAddress()), "Probe lost during promotion");
        on(replacement, true, replacement, "Replacement");
        check(!supportsContinuity() && !supportsV2() && pairingAddress().isEmpty(), "Replacement inherited old handshake");
        replacement.probe(1, 0, null);
        check(supportsContinuity() && !supportsV2(), "Legacy macOS peer");
        replacement.probe(1, 1, null);
        check(supportsV2(), "New handshake was ignored");
        replacement.probe(0, 0, null);
        check(supportsV2(), "A probe without versions must not end the handshake");
        replacement.probe(2, 1, null);
        check(!supportsV2(), "V2 requires continuity");
        on(ble, false, replacement, "Old disconnect dropped current session");
        on(wifi, true, wifi, "Restored Wi-Fi must take over");
        on(replacement, false, wifi, "Wi-Fi stays");
        on(wifi, false, null, "Both offline");
        Channel cellular = new Channel(Medium.MOBILE), cellular2 = new Channel(Medium.MOBILE);
        on(cellular, true, cellular, "Mobile data must work without local routes");
        on(ble, true, ble, "Bluetooth first");
        on(cellular, true, ble, "Late mobile promotion displaced Bluetooth");
        on(wifi, true, wifi, "Wi-Fi first");
        on(ble, false, wifi, "Wi-Fi stays");
        on(cellular, false, wifi, "Local precedence lost after mobile teardown");
        on(cellular, true, wifi, "Wi-Fi first");
        on(wifi, false, cellular, "Mobile data must take over");
        on(cellular2, true, cellular2, "Replacement");
        on(cellular, false, cellular2, "Old mobile disconnect cleared new route");
        on(cellular2, false, null, "All routes offline");
        System.out.println("Android selection, session identity and reordered route messages passed");
    }
}
