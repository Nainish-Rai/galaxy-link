package local.galaxylink;

import java.net.Socket;
import java.util.*;

/** What this version adds to `BlePower`: bonded devices and reading the signal. */
final class BleSignal {
    public static void main(String[] args) throws Exception {
        BluetoothDevice.bonded = true;
        Context context = new Context();
        Socket[] open = new Socket[1];
        BlePipe pipe = new BlePipe(context, UUID.randomUUID(), new BlePipe.Listener() {
            public void onState(String state) {}
            public void onReady(Socket socket) { synchronized (open) { open[0] = socket; open.notifyAll(); } }
        });
        List<Integer> heard = Collections.synchronizedList(new ArrayList<>());
        pipe.readSignal(heard::add);
        assert heard.isEmpty() : "no connection, no reading";
        context.manager.adapter.enabled = true;
        pipe.start();
        try {
            BluetoothLeScanner scanner = context.manager.adapter.scanner;
            for (int n = 0; n < 1000 && scanner.active == null; n++) Thread.sleep(2);
            ScanResult result = new ScanResult();
            scanner.active.onScanResult(1, result);
            synchronized (open) { if (open[0] == null) open.wait(2000); }
            BluetoothGatt gatt = result.device.gatt;
            assert open[0] != null && !gatt.closed : "a service change on connect must not end the link";
            pipe.readSignal(heard::add);
            gatt.rssi = -81;
            pipe.readSignal(heard::add);
            gatt.status = 133;
            pipe.readSignal(heard::add);
            assert heard.equals(Arrays.asList(-60, -81)) : heard;
            gatt.callback.onReadRemoteRssi(gatt, -50, 0);
            assert heard.size() == 2 : "an unasked reading reaches nobody";
            gatt.callback.onServiceChanged(gatt);
            for (int n = 0; n < 1000 && !gatt.closed; n++) Thread.sleep(2);
            assert gatt.closed : "a later service change still ends the link";
        } finally { pipe.stop(); }
        System.out.println("BLE signal checks passed: bonded connect, live readings, failures and later service changes");
    }
}
