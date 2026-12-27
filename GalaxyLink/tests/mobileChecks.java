package local.galaxylink;

import java.io.*;
import java.net.Socket;
import java.security.PrivateKey;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;

// Queue waits consume simulated time until either an event posts or the deadline expires.
class SystemClock {
    static long now;
    static long elapsedRealtime() { return now; }
}
class ArrayBlockingQueue<T> {
    private T pending;
    ArrayBlockingQueue(int capacity) { if (capacity != 1) throw new AssertionError(); }
    void offer(T value) { pending = value; }
    T take() throws InterruptedException { return poll(Long.MAX_VALUE, TimeUnit.MILLISECONDS); }
    T poll(long delay, TimeUnit unit) throws InterruptedException {
        long ms = unit.toMillis(delay);
        long end = ms == Long.MAX_VALUE ? ms : SystemClock.now + ms;
        while (pending == null) {
            if (ms <= 0 || MobileChecks.events.isEmpty()) throw new AssertionError("invalid wait");
            if (MobileChecks.events.peek().at >= end) {
                SystemClock.now = end;
                if (++MobileChecks.timeouts > 5000) throw new AssertionError("busy loop");
                return null;
            }
            MobileChecks.Step next = MobileChecks.events.remove();
            SystemClock.now = next.at;
            next.event.run();
        }
        T value = pending;
        pending = null;
        return value;
    }
}
class Build { static class VERSION { static int SDK_INT = 34; } }
class Bridge { static boolean enabled(Context c, String key) { return c.enabled; } }
class Context {
    boolean enabled = true;
    final ConnectivityManager cm = new ConnectivityManager();
    ConnectivityManager getSystemService(Class<ConnectivityManager> cls) { return cm; }
}
class Network {}
class LinkProperties {}
class NetworkCapabilities {
    static final int TRANSPORT_CELLULAR = 1, TRANSPORT_WIFI = 2, TRANSPORT_VPN = 4,
        NET_CAPABILITY_NOT_VPN = 8, NET_CAPABILITY_VALIDATED = 16, NET_CAPABILITY_INTERNET = 32;
    int flags = TRANSPORT_CELLULAR | NET_CAPABILITY_VALIDATED | NET_CAPABILITY_INTERNET | NET_CAPABILITY_NOT_VPN;
    boolean hasTransport(int flag) { return (flags & flag) != 0; }
    boolean hasCapability(int flag) { return (flags & flag) != 0; }
}
class ConnectivityManager {
    abstract static class NetworkCallback {
        abstract void onLost(Network n);
        abstract void onAvailable(Network n);
        abstract void onCapabilitiesChanged(Network n, NetworkCapabilities c);
    }
    boolean fail;
    NetworkCallback watching;
    Network active;
    NetworkCapabilities caps = new NetworkCapabilities();
    Network getActiveNetwork() { return active; }
    NetworkCapabilities getNetworkCapabilities(Network n) { return caps; }
    void registerDefaultNetworkCallback(NetworkCallback callback) {
        if (fail) throw new RuntimeException();
        if (watching != null) throw new AssertionError("duplicate registration");
        watching = callback;
    }
    void unregisterNetworkCallback(NetworkCallback callback) {
        if (watching != callback) throw new AssertionError("callback leak");
        watching = null;
    }
}
class MobileChecks {
    static final PrivateKey key = new PrivateKey() {
        public String getFormat() { return null; }
        public String getAlgorithm() { return null; }
        public byte[] getEncoded() { throw new AssertionError(); }
    };
    static class Step { long at; Runnable event; }
    static final ArrayDeque<Step> events = new ArrayDeque<>();
    static long cursor;
    static int timeouts, attempts, standbyTimeouts;
    static boolean standbyWatcher;
    static boolean direct = true, local = true;
    static Child last;
    static class Child extends Process {
        boolean alive = true;
        Runnable read;
        public OutputStream getOutputStream() { throw new AssertionError(); }
        public InputStream getErrorStream() { throw new AssertionError(); }
        public InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
        public boolean isAlive() { return alive; }
        public int exitValue() { return 0; }
        public int waitFor() { return 0; }
        public void destroy() { alive = false; }
    }
    static Child connect(Runnable read) {
        attempts++;
        last = new Child();
        last.read = read;
        return last;
    }
    static void after(long ms, Runnable event) {
        Step step = new Step();
        step.at = cursor += ms;
        step.event = event;
        events.add(step);
    }
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message + " at " + SystemClock.now);
    }
    public static void main(String[] args) {
        Context app = new Context();
        ConnectivityManager cm = app.cm;
        MobilePipe pipe = new MobilePipe(app, new MobilePipe.Listener() {
            public boolean localConnected() { return local; }
            public void session(Socket s) { throw new AssertionError("real socket"); }
        });
        after(3_600_001, () -> {
            System.out.println("Mobile supervisor timed wakes in one simulated local-sync hour: " + timeouts);
            check(attempts == 0, "local standby");
            standbyTimeouts = timeouts;
            standbyWatcher = cm.watching != null;
            timeouts = 0;
            local = false;
            pipe.refresh();
        });
        after(1, () -> {
            check(cm.watching != null, "callback registration");
            cm.active = new Network();
            cm.caps.flags |= NetworkCapabilities.TRANSPORT_WIFI;
            cm.watching.onAvailable(cm.active);
        });
        after(1, () -> {
            check(attempts == 0, "Wi-Fi must not use cellular");
            cm.caps.flags ^= NetworkCapabilities.TRANSPORT_WIFI | NetworkCapabilities.TRANSPORT_VPN;
            cm.watching.onCapabilitiesChanged(cm.active, cm.caps);
        });
        after(1, () -> {
            check(attempts == 0, "VPN must not use cellular");
            cm.caps.flags ^= NetworkCapabilities.TRANSPORT_VPN | NetworkCapabilities.NET_CAPABILITY_VALIDATED;
            cm.watching.onCapabilitiesChanged(cm.active, cm.caps);
        });
        after(1, () -> {
            check(attempts == 0, "unvalidated network");
            cm.caps.flags |= NetworkCapabilities.NET_CAPABILITY_VALIDATED;
            cm.watching.onCapabilitiesChanged(cm.active, cm.caps);
        });
        after(3_600_001, () -> {
            System.out.println("Mobile supervisor timed wakes in one simulated direct hour: " + timeouts);
            check(standbyTimeouts == 0 && !standbyWatcher, "local standby polling");
            check(timeouts == 0 && attempts == 1 && last.alive, "stable direct session");
            last.read.run(); // EOF, even if the process has not yet been reaped
        });
        after(2_999, () -> check(!last.alive && attempts == 1, "EOF teardown or early retry"));
        after(2, () -> {
            check(attempts == 2, "first retry");
            last.read.run();
        });
        after(5_999, () -> check(attempts == 2, "exponential backoff"));
        after(2, () -> {
            check(attempts == 3, "second retry");
            direct = false;
            cm.active = new Network();
            cm.watching.onAvailable(cm.active);
        });
        after(89_999, () -> check(attempts == 4 && last.alive, "premature setup timeout"));
        after(2, () -> {
            check(!last.alive && attempts == 4, "stalled setup");
            direct = true;
            cm.active = new Network();
            cm.watching.onAvailable(cm.active);
        });
        after(1, () -> {
            check(attempts == 5 && last.alive, "new network inherits old backoff");
            Network old = cm.active;
            cm.active = null;
            cm.watching.onLost(old);
        });
        after(1, () -> {
            check(!last.alive, "lost default network");
            app.enabled = false;
            pipe.refresh();
        });
        after(1, () -> {
            check(cm.watching == null, "disabled callback");
            cm.fail = true;
            app.enabled = true;
            pipe.refresh();
        });
        after(1, () -> { cm.active = new Network(); });
        after(30_000, () -> {
            check(attempts == 6 && last.alive && cm.watching == null, "fallback recheck");
            cm.fail = false;
            cm.caps.flags |= NetworkCapabilities.TRANSPORT_VPN;
        });
        after(2_000, () -> {
            check(!last.alive && cm.watching != null, "callback recovery and VPN cutover");
            cm.caps.flags ^= NetworkCapabilities.TRANSPORT_VPN;
            cm.watching.onCapabilitiesChanged(cm.active, cm.caps);
        });
        after(1, () -> {
            check(attempts == 7 && last.alive, "restored mobile");
            local = true;
            pipe.refresh();
        });
        after(1, () -> {
            check(!last.alive && cm.watching == null, "local takeover");
            pipe.stop();
        });
        pipe.run();
        check(events.isEmpty() && cm.watching == null, "script did not finish");
        System.out.println("Mobile callback recovery, eligibility, setup timeout, child exit, backoff and handoff passed");
    }
}
