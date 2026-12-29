package local.galaxylink;

import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelUuid;
import android.os.SystemClock;
import java.io.*;
import java.net.*;
import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.*;

import static java.util.concurrent.TimeUnit.SECONDS;

/** BLE carries the same mutually authenticated TLS stream as Wi-Fi. No preamble or pairing data. */
@SuppressWarnings("deprecation")
final class BlePipe {
    interface Listener {
        void onReady(Socket socket);
        void onState(String state);
    }

    private static final UUID RX = UUID.fromString("11c62fd2-4135-4a9c-8c9f-a60bd7424d01");
    private static final UUID TX = UUID.fromString("11c62fd2-4135-4a9c-8c9f-a60bd7424d02");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final int WRITE = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
    private final Context app;
    private final UUID service;
    private final Listener listener;
    private volatile Thread worker;
    private volatile long nextScan;
    private volatile Session live;

    BlePipe(Context app, UUID service, Listener listener) {
        this.app = app.getApplicationContext();
        this.service = service;
        this.listener = listener;
    }

    synchronized void start() {
        if (worker == null) {
            worker = new Thread(this::run, "GalaxyLink-BLE");
            worker.start();
        }
    }

    synchronized void stop() {
        Thread current = worker;
        worker = null;
        if (current != null) current.interrupt();
    }

    // Only the authenticated socket can change priority. Don't block Link's route lock
    // on a binder call, or let a delayed handoff affect a replacement connection.
    void setStandby(Socket socket, boolean standby) {
        Session session = live;
        if (session == null || session.client != socket) return;
        session.handler.post(() -> {
            if (session != live || session.ended.getCount() == 0 || session.standby == standby) return;
            try {
                int priority = standby ? BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER
                                       : BluetoothGatt.CONNECTION_PRIORITY_BALANCED;
                if (session.gatt.requestConnectionPriority(priority)) session.standby = standby;
            } catch (RuntimeException ignored) { /* Optional controller hint. */ }
        });
    }

    /** One reading of the live connection. Nothing is reported without one. */
    void readSignal(java.util.function.IntConsumer result) {
        Session session = live;
        if (session == null) return;
        session.handler.post(() -> {
            if (session != live || session.ended.getCount() == 0) return;
            session.signal = result;
            try { if (!session.gatt.readRemoteRssi()) session.signal = null; }
            catch (RuntimeException unavailable) { session.signal = null; }
        });
    }

    private boolean permitted() {
        return Build.VERSION.SDK_INT < 31 ||
                (app.checkSelfPermission("android.permission.BLUETOOTH_SCAN") == PackageManager.PERMISSION_GRANTED
                && app.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") == PackageManager.PERMISSION_GRANTED);
    }

    private BluetoothAdapter adapter() {
        BluetoothManager manager = app.getSystemService(BluetoothManager.class);
        return manager == null ? null : manager.getAdapter();
    }

    private final class RadioEvents extends BroadcastReceiver {
        final Thread owner = Thread.currentThread();
        final ArrayBlockingQueue<Boolean> ready = new ArrayBlockingQueue<>(1);

        boolean register(Handler handler) {
            IntentFilter filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
            try {
                // The Bluetooth service can run outside the system UID. Treat its
                // broadcast as a hint only and always check actual adapter state.
                if (Build.VERSION.SDK_INT >= 33)
                    app.registerReceiver(this, filter, null, handler, Context.RECEIVER_EXPORTED);
                else app.registerReceiver(this, filter, null, handler);
                return true;
            } catch (RuntimeException unavailable) { return false; }
        }

        @Override public void onReceive(Context context, Intent intent) {
            if (worker != owner || !BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) return;
            try {
                BluetoothAdapter adapter = adapter();
                if (adapter != null && permitted() && adapter.isEnabled()) ready.offer(true);
                else owner.interrupt(); // Abort discovery, setup or session even if GATT misses disconnect.
            } catch (RuntimeException unavailable) { ready.offer(true); }
        }
    }

    private void run() {
        Thread owner = Thread.currentThread();
        HandlerThread callbacks = new HandlerThread("GalaxyLink-GATT");
        callbacks.start();
        Handler handler = new Handler(callbacks.getLooper());
        RadioEvents events = new RadioEvents();
        boolean registered = false;
        int backoff = Core.backoff(Core.BLUETOOTH, 0);
        try {
            while (worker == owner) {
                try {
                    if (!registered) registered = events.register(handler);
                    events.ready.clear(); // Before the state check so a concurrent enable can't be lost.
                    BluetoothAdapter adapter = adapter();
                    boolean allowed = permitted();
                    if (!allowed || adapter == null || !adapter.isEnabled()) {
                        listener.onState(!allowed ? "Allow Nearby devices" : "Waiting for Bluetooth");
                        if (registered && allowed && adapter != null) events.ready.take();
                        else events.ready.poll(15, SECONDS);
                        backoff = Core.backoff(Core.BLUETOOTH, 0);
                        continue;
                    }
                    long delay = nextScan - SystemClock.elapsedRealtime();
                    if (delay > 0) Thread.sleep(delay);
                    if (worker != owner) return;
                    listener.onState("Looking for your Mac over Bluetooth");
                    BluetoothDevice mac = find(adapter, registered);
                    if (worker != owner) return;
                    listener.onState("Connecting over Bluetooth");
                    long started = SystemClock.elapsedRealtime();
                    try (Session session = new Session(handler)) {
                        session.connect(mac);
                    } finally {
                        if (SystemClock.elapsedRealtime() - started >= 30000) backoff = Core.backoff(Core.BLUETOOTH, 0);
                    }
                } catch (InterruptedException stoppedOrRadioOff) {
                    backoff = Core.backoff(Core.BLUETOOTH, 0);
                    continue;
                } catch (Exception unavailable) {
                    // Adapter resets, expired scans, failed operations and closed streams all retry.
                }
                if (worker != owner) return;
                listener.onState("Reconnecting over Bluetooth");
                try {
                    backoff = Core.backoff(Core.BLUETOOTH, events.ready.poll(backoff, SECONDS) == null ? backoff : 0);
                } catch (InterruptedException stoppedOrRadioOff) { backoff = Core.backoff(Core.BLUETOOTH, 0); }
            }
        } finally {
            if (registered) try { app.unregisterReceiver(events); } catch (RuntimeException ignored) {}
            callbacks.quitSafely();
            synchronized (this) { if (worker == owner) worker = null; }
        }
    }

    private BluetoothDevice find(BluetoothAdapter adapter, boolean watchingPower) throws Exception {
        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) throw new IOException();
        CompletableFuture<BluetoothDevice> result = new CompletableFuture<>();
        ScanCallback scan = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult advertisement) {
                if (advertisement.isConnectable()) result.complete(advertisement.getDevice());
            }
            @Override public void onScanFailed(int code) { result.completeExceptionally(new IOException()); }
        };
        ScanFilter filter = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(service)).build();
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build();
        // Stay below Android's scan throttling threshold even on repeated immediate failures.
        nextScan = SystemClock.elapsedRealtime() + 7500;
        try {
            scanner.startScan(Collections.singletonList(filter), settings, scan);
            return result.get(watchingPower ? 120 : 15, SECONDS);
        } finally {
            try { scanner.stopScan(scan); } catch (RuntimeException ignored) {}
        }
    }

    /** A fresh callback per attempt keeps late callbacks out of subsequent sessions. */
    private final class Session extends BluetoothGattCallback implements AutoCloseable {
        final Handler handler;
        boolean standby;
        volatile boolean discovering;
        /** Handler thread only. */
        java.util.function.IntConsumer signal;
        final CompletableFuture<Void> connected = new CompletableFuture<>();
        final CompletableFuture<Integer> mtu = new CompletableFuture<>();
        final CompletableFuture<Void> discovered = new CompletableFuture<>();
        final CompletableFuture<Void> subscribed = new CompletableFuture<>();
        final CountDownLatch ended = new CountDownLatch(1);
        final ArrayBlockingQueue<byte[]> notifications = new ArrayBlockingQueue<>(256);
        final Semaphore written = new Semaphore(0);
        BluetoothGatt gatt;
        Socket client, pump;
        Thread reader, writer;

        Session(Handler handler) { this.handler = handler; }

        private void fail() {
            if (ended.getCount() == 0) return;
            ended.countDown();
            IOException disconnected = new IOException();
            connected.completeExceptionally(disconnected);
            mtu.completeExceptionally(disconnected);
            discovered.completeExceptionally(disconnected);
            subscribed.completeExceptionally(disconnected);
            written.release();
        }

        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            if (status != 0 || state == BluetoothProfile.STATE_DISCONNECTED) fail();
            else if (state == BluetoothProfile.STATE_CONNECTED) connected.complete(null);
        }

        @Override public void onMtuChanged(BluetoothGatt g, int size, int status) {
            mtu.complete(status == 0 ? size : 23);
        }

        @Override public void onReadRemoteRssi(BluetoothGatt g, int rssi, int status) {
            java.util.function.IntConsumer waiting = signal;
            signal = null;
            if (status == 0 && waiting != null) waiting.accept(rssi);
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (status == 0) discovered.complete(null); else fail();
        }

        // Android can report this for a bonded Mac as soon as it connects. Until discovery starts
        // there is nothing stale to drop.
        @Override public void onServiceChanged(BluetoothGatt g) { if (discovering) fail(); }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            if (status == 0 && CCCD.equals(d.getUuid()) && TX.equals(d.getCharacteristic().getUuid()))
                subscribed.complete(null);
            else fail();
        }

        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            if (status == 0 && RX.equals(c.getUuid())) written.release(); else fail();
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            onCharacteristicChanged(g, c, c.getValue());
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] bytes) {
            if (!TX.equals(c.getUuid()) || ended.getCount() == 0) return;
            // Never drop bytes in a live stream. If the consumer stalls, renegotiate TLS.
            if (bytes == null || bytes.length > 512 || !notifications.offer(bytes.clone())) fail();
        }

        void connect(BluetoothDevice mac) throws Exception {
            gatt = mac.connectGatt(app, false, this, BluetoothDevice.TRANSPORT_LE,
                    BluetoothDevice.PHY_LE_1M_MASK, handler);
            if (gatt == null) throw new IOException();
            connected.get(20, SECONDS);
            int size = 23;
            if (gatt.requestMtu(517)) {
                try { size = mtu.get(5, SECONDS); }
                catch (TimeoutException ignored) { /* Use the minimum ATT MTU. */ }
            }
            discovering = true;
            if (!gatt.discoverServices()) throw new IOException();
            discovered.get(15, SECONDS);
            BluetoothGattService server = gatt.getService(service);
            if (server == null) throw new IOException();
            BluetoothGattCharacteristic rx = server.getCharacteristic(RX);
            BluetoothGattCharacteristic tx = server.getCharacteristic(TX);
            if (rx == null || tx == null || !gatt.setCharacteristicNotification(tx, true)) throw new IOException();
            BluetoothGattDescriptor cccd = tx.getDescriptor(CCCD);
            if (cccd == null) throw new IOException();
            byte[] enable = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE;
            boolean queued = Build.VERSION.SDK_INT >= 33
                    ? gatt.writeDescriptor(cccd, enable) == BluetoothStatusCodes.SUCCESS
                    : cccd.setValue(enable) && gatt.writeDescriptor(cccd);
            if (!queued) throw new IOException();
            subscribed.get(10, SECONDS);
            if (ended.getCount() != 0 && Thread.currentThread() == worker) {
                openPair();
                int fragment = Math.min(512, Math.max(20, size - 3));
                reader = new Thread(() -> toMac(rx, fragment), "GalaxyLink-BLE-Write");
                writer = new Thread(this::fromMac, "GalaxyLink-BLE-Read");
                reader.start();
                writer.start();
                live = this;
                listener.onReady(client);
                // GATT disconnect, pump EOF (including TLS timeouts), radio off and
                // stop() all end this wait. A healthy link needs no watchdog poll.
                ended.await();
            }
        }

        private void openPair() throws IOException {
            InetAddress loopback = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
            try (ServerSocket server = new ServerSocket(0, 1, loopback)) {
                server.setSoTimeout(2000);
                client = new Socket(Proxy.NO_PROXY);
                client.bind(new InetSocketAddress(loopback, 0));
                client.connect(server.getLocalSocketAddress(), 2000);
                pump = server.accept();
                if (!client.getLocalSocketAddress().equals(pump.getRemoteSocketAddress())
                        || !client.getRemoteSocketAddress().equals(pump.getLocalSocketAddress()))
                    throw new IOException();
            }
            client.setTcpNoDelay(true);
            pump.setTcpNoDelay(true);
        }

        private void toMac(BluetoothGattCharacteristic rx, int fragment) {
            try {
                InputStream input = pump.getInputStream();
                byte[] buffer = new byte[fragment];
                rx.setWriteType(WRITE);
                while (ended.getCount() != 0) {
                    int count = input.read(buffer);
                    if (count < 0 || ended.getCount() == 0) return;
                    byte[] part = Arrays.copyOf(buffer, count);
                    boolean queued = Build.VERSION.SDK_INT >= 33
                            ? gatt.writeCharacteristic(rx, part, WRITE) == BluetoothStatusCodes.SUCCESS
                            : rx.setValue(part) && gatt.writeCharacteristic(rx);
                    if (!queued || !written.tryAcquire(12, SECONDS)) return;
                }
            } catch (IOException | RuntimeException | InterruptedException ignored) {
            } finally { fail(); }
        }

        private void fromMac() {
            try {
                OutputStream output = pump.getOutputStream();
                while (ended.getCount() != 0) output.write(notifications.take());
            } catch (IOException | InterruptedException ignored) {
            } finally { fail(); }
        }

        @Override public void close() {
            if (live == this) live = null;
            fail();
            if (reader != null) reader.interrupt();
            if (writer != null) writer.interrupt();
            if (pump != null) try { pump.close(); } catch (IOException ignored) {}
            if (client != null) try { client.close(); } catch (IOException ignored) {}
            if (gatt != null) {
                try { gatt.disconnect(); } catch (RuntimeException ignored) {}
                try { gatt.close(); } catch (RuntimeException ignored) {}
            }
        }
    }
}
