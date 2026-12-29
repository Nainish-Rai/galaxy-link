package local.galaxylink;

import java.net.Socket;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Real worker and socket pump, no radio, clock changes or external connections. */
final class BlePower implements BlePipe.Listener {
    final Context context = new Context();
    final BlePipe pipe = new BlePipe(context, UUID.randomUUID(), this);
    volatile Thread worker;
    volatile Socket client;

    @Override public void onState(String state) { worker = Thread.currentThread(); }
    @Override public void onReady(Socket socket) { client = socket; }

    private static void check(BooleanSupplier condition, String failure) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= deadline) throw new AssertionError(failure);
            Thread.sleep(2);
        }
    }

    boolean waiting() { return worker != null && worker.getState() == Thread.State.WAITING; }

    void run() throws Exception {
        BluetoothLeScanner scanner = context.manager.adapter.scanner;
        pipe.start();
        try {
            check(this::waiting, "radio off must block until broadcast, not poll");
            context.power(true);
            check(() -> scanner.active != null, "enable did not start discovery");
            context.power(false);
            check(() -> scanner.active == null && waiting(), "adapter off did not cancel pending scan");

            context.power(true);
            check(() -> scanner.active != null, "radio restart did not resume scan");
            ScanResult result = new ScanResult();
            scanner.active.onScanResult(1, result);
            check(() -> client != null && waiting(), "healthy session should have no timed watchdog");
            BluetoothGatt gatt = result.device.gatt;
            pipe.setStandby(new Socket(), true); // unrelated connection
            assert gatt.priorities.isEmpty();
            pipe.setStandby(client, true);
            pipe.setStandby(client, true);
            pipe.setStandby(client, false);
            assert gatt.priorities.equals(Arrays.asList(BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER,
                    BluetoothGatt.CONNECTION_PRIORITY_BALANCED)) : gatt.priorities;

            // Exercise both directions of the real socket pump after promotion.
            client.setSoTimeout(2000);
            client.getOutputStream().write(42);
            assert Integer.valueOf(42).equals(gatt.writes.poll(2, TimeUnit.SECONDS));
            gatt.callback.onCharacteristicChanged(gatt, gatt.tx, new byte[] { 51 });
            assert client.getInputStream().read() == 51;

            Socket first = client;
            client.close();
            check(() -> gatt.closed, "TLS close must release GATT without a watchdog");
            context.power(true); // skip retry backoff
            check(() -> scanner.active != null, "reconnect after socket close");
            ScanResult second = new ScanResult();
            scanner.active.onScanResult(1, second);
            check(() -> client != first && waiting(), "reconnect to replacement socket");
            pipe.setStandby(first, true);
            assert second.device.gatt.priorities.isEmpty();
            BluetoothGatt replacement = second.device.gatt;
            replacement.callback.onConnectionStateChange(replacement, 0, BluetoothProfile.STATE_DISCONNECTED);
            check(() -> replacement.closed && client.isClosed(), "GATT disconnect must close sockets");
            context.power(true);
            check(() -> scanner.active != null, "reconnect after GATT disconnect");
            ScanResult third = new ScanResult();
            scanner.active.onScanResult(1, third);
            check(() -> !client.isClosed() && waiting(), "third connection never opened");
            context.power(false);
            check(() -> third.device.gatt.closed && client.isClosed() && waiting(),
                    "radio off without a GATT callback must release both sockets");
        } finally { pipe.stop(); }
        check(() -> context.receiver == null && !worker.isAlive(), "stop must unregister and exit");
    }

    public static void main(String[] args) throws Exception {
        new BlePower().run();
        BlePower fallback = new BlePower();
        fallback.context.reject = true;
        fallback.pipe.start();
        try {
            check(() -> fallback.worker != null && fallback.worker.getState() == Thread.State.TIMED_WAITING,
                    "registration failure must allow a bounded retry");
        } finally { fallback.pipe.stop(); }
        System.out.println("BLE idle checks passed: event waits while off and connected, scan cancellation, " +
                "standby, promotion, duplex transfer, socket and GATT close, replacement, receiver shutdown and retry");
    }
}

// Android doubles for the JVM. The shell test also compiles BlePipe against the Android SDK.
class Build { static class VERSION { static int SDK_INT = 34; } }
class SystemClock { static long time; static long elapsedRealtime() { return time += 10000; } }
class PackageManager { static int PERMISSION_GRANTED = 0; }
class HandlerThread {
    HandlerThread(String name) {}
    void start() {}
    Object getLooper() { return this; }
    void quitSafely() {}
}
class Handler { Handler(Object looper) {} void post(Runnable r) { r.run(); } }
class Intent { String getAction() { return BluetoothAdapter.ACTION_STATE_CHANGED; } }
class IntentFilter { IntentFilter(String action) { assert action.equals(BluetoothAdapter.ACTION_STATE_CHANGED); } }
abstract class BroadcastReceiver { abstract void onReceive(Context c, Intent intent); }
class Context {
    static int RECEIVER_EXPORTED = 2;
    final BluetoothManager manager = new BluetoothManager();
    volatile BroadcastReceiver receiver;
    boolean reject;
    Context getApplicationContext() { return this; }
    int checkSelfPermission(String permission) { return 0; }
    BluetoothManager getSystemService(Class<?> service) { return manager; }
    void registerReceiver(BroadcastReceiver r, IntentFilter filter, String permission, Handler h, int... flags) {
        if (reject) throw new SecurityException();
        receiver = r;
    }
    void unregisterReceiver(BroadcastReceiver r) { assert receiver == r; receiver = null; }
    void power(boolean on) {
        manager.adapter.enabled = on;
        receiver.onReceive(this, new Intent());
    }
}
class BluetoothManager {
    final BluetoothAdapter adapter = new BluetoothAdapter();
    BluetoothAdapter getAdapter() { return adapter; }
}
class BluetoothAdapter {
    static final String ACTION_STATE_CHANGED = "state";
    volatile boolean enabled;
    final BluetoothLeScanner scanner = new BluetoothLeScanner();
    boolean isEnabled() { return enabled; }
    BluetoothLeScanner getBluetoothLeScanner() { return scanner; }
}
class ParcelUuid { ParcelUuid(UUID uuid) {} }
class ScanFilter {
    static class Builder {
        Builder setServiceUuid(ParcelUuid uuid) { return this; }
        ScanFilter build() { return new ScanFilter(); }
    }
}
class ScanSettings {
    static int SCAN_MODE_LOW_POWER = 0;
    static class Builder {
        Builder setScanMode(int mode) { assert mode == SCAN_MODE_LOW_POWER; return this; }
        ScanSettings build() { return new ScanSettings(); }
    }
}
abstract class ScanCallback {
    abstract void onScanResult(int type, ScanResult result);
    abstract void onScanFailed(int code);
}
class ScanResult {
    final BluetoothDevice device = new BluetoothDevice();
    boolean isConnectable() { return true; }
    BluetoothDevice getDevice() { return device; }
}
class BluetoothLeScanner {
    volatile ScanCallback active;
    void startScan(List<ScanFilter> filters, ScanSettings s, ScanCallback cb) {
        assert active == null && filters.size() == 1;
        active = cb;
    }
    void stopScan(ScanCallback cb) { assert active == cb; active = null; }
}
class BluetoothProfile { static int STATE_DISCONNECTED = 0, STATE_CONNECTED = 2; }
class BluetoothStatusCodes { static int SUCCESS = 0; }
class BluetoothDevice {
    static int TRANSPORT_LE = 2, PHY_LE_1M_MASK = 1;
    /** Android reports a service change to a bonded device as soon as it connects. */
    static volatile boolean bonded;
    final BluetoothGatt gatt = new BluetoothGatt();
    BluetoothGatt connectGatt(Context app, boolean auto, BluetoothGattCallback cb, int tx, int phy, Handler h) {
        gatt.callback = cb;
        cb.onConnectionStateChange(gatt, 0, BluetoothProfile.STATE_CONNECTED);
        if (bonded) cb.onServiceChanged(gatt);
        return gatt;
    }
}
abstract class BluetoothGattCallback {
    void onReadRemoteRssi(BluetoothGatt g, int rssi, int status) {}
    abstract void onConnectionStateChange(BluetoothGatt g, int status, int state);
    abstract void onMtuChanged(BluetoothGatt g, int size, int status);
    abstract void onServicesDiscovered(BluetoothGatt g, int status);
    abstract void onServiceChanged(BluetoothGatt g);
    abstract void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status);
    abstract void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status);
    abstract void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c);
    abstract void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] data);
}
class BluetoothGatt {
    static int CONNECTION_PRIORITY_LOW_POWER = 2, CONNECTION_PRIORITY_BALANCED = 0;
    final List<Integer> priorities = new ArrayList<>();
    final BlockingQueue<Integer> writes = new LinkedBlockingQueue<>();
    BluetoothGattCallback callback;
    BluetoothGattCharacteristic tx;
    volatile boolean closed;
    boolean requestConnectionPriority(int priority) { return priorities.add(priority); }
    volatile int rssi = -60, status;
    boolean readRemoteRssi() { callback.onReadRemoteRssi(this, rssi, status); return true; }
    boolean requestMtu(int size) { return false; }
    boolean discoverServices() { callback.onServicesDiscovered(this, 0); return true; }
    BluetoothGattService getService(UUID uuid) { return new BluetoothGattService(); }
    boolean setCharacteristicNotification(BluetoothGattCharacteristic tx, boolean on) { this.tx = tx; return true; }
    int writeDescriptor(BluetoothGattDescriptor d, byte[] data) {
        callback.onDescriptorWrite(this, d, 0);
        return 0;
    }
    boolean writeDescriptor(BluetoothGattDescriptor d) { return false; }
    int writeCharacteristic(BluetoothGattCharacteristic c, byte[] bytes, int mode) {
        for (byte b : bytes) writes.add((int)b);
        callback.onCharacteristicWrite(this, c, 0);
        return 0;
    }
    boolean writeCharacteristic(BluetoothGattCharacteristic c) { return false; }
    void disconnect() {}
    void close() { closed = true; }
}
class BluetoothGattService {
    BluetoothGattCharacteristic getCharacteristic(UUID uuid) { return new BluetoothGattCharacteristic(uuid); }
}
class BluetoothGattCharacteristic {
    static int WRITE_TYPE_DEFAULT = 2;
    final UUID id;
    BluetoothGattCharacteristic(UUID id) { this.id = id; }
    UUID getUuid() { return id; }
    BluetoothGattDescriptor getDescriptor(UUID uuid) { return new BluetoothGattDescriptor(this, uuid); }
    void setWriteType(int write) {}
    byte[] getValue() { return null; }
    boolean setValue(byte[] data) { return true; }
}
class BluetoothGattDescriptor {
    static byte[] ENABLE_NOTIFICATION_VALUE = {1, 0};
    final BluetoothGattCharacteristic c;
    final UUID id;
    BluetoothGattDescriptor(BluetoothGattCharacteristic c, UUID id) { this.c = c; this.id = id; }
    BluetoothGattCharacteristic getCharacteristic() { return c; }
    UUID getUuid() { return id; }
    boolean setValue(byte[] data) { return true; }
}
