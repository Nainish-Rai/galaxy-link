package local.galaxylink;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;

/** `link.sh` pastes the production Wi-Fi discovery code over the marker. */
class Link {
    private static final int PORT = 49387;
    private static final String MAC = "GalaxyLink-test";
    static Link active;
    private final ArrayBlockingQueue<Boolean> wake = new ArrayBlockingQueue<>(1);
    private final NsdManager nsd = new NsdManager();
    private final String name = MAC;
    private InetAddress discovered;
    private Discovery discovery;
    private boolean local(Network wifi, InetAddress address) { return address.isSiteLocalAddress(); }
    //PRODUCTION
    static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    private static Link searching() {
        Link link = active = new Link();
        link.discover(new Network());
        Log.lines.clear();
        return link;
    }
    private void found(String service) { discovery.onServiceFound(new NsdServiceInfo(service, 0, null)); }
    private static NsdServiceInfo at(int port, String address) throws Exception {
        return new NsdServiceInfo(MAC, port, InetAddress.getByName(address));
    }
    private void expect(String address, String message) throws Exception {
        InetAddress want = address == null ? null : InetAddress.getByName(address);
        check(want == null ? discovered == null : want.equals(discovered), message);
        check((wake.poll() != null) == (want != null), message + " (wake)");
        discovered = null;
    }

    private static void finds() throws Exception {
        Link link = searching();
        link.found("GalaxyLink-other");
        check(link.nsd.resolving.isEmpty(), "Another Mac was looked up");
        link.found(MAC.toUpperCase(java.util.Locale.ROOT));
        check(link.nsd.resolving.size() == 1, "The paired Mac was found but never looked up");
        link.nsd.resolved(0, at(PORT, "192.168.7.2"));
        link.expect("192.168.7.2", "Address of the paired Mac");

        link.found(MAC);
        link.nsd.resolved(0, at(PORT + 1, "192.168.7.2"));
        link.expect(null, "Wrong port");
        link.found(MAC);
        link.nsd.resolved(0, at(PORT, "203.0.113.2"));
        link.expect(null, "Address outside the local network");
        check(Log.lines.isEmpty(), "Ordinary lookups must not log");
    }

    private static void repeats() throws Exception {
        Link link = searching();
        link.found(MAC);
        link.found(MAC);
        check(link.nsd.resolving.size() == 2, "A second sighting during a lookup was lost");
        link.nsd.resolved(0, at(PORT, "192.168.7.2"));
        link.expect("192.168.7.2", "First lookup");
        link.nsd.resolved(0, at(PORT, "192.168.7.3"));
        link.expect("192.168.7.3", "Second lookup");
    }

    private static void fails() throws Exception {
        Link link = searching();
        link.found(MAC);
        link.nsd.failed(0, at(0, "192.168.7.2"), 3);
        link.expect(null, "Failed lookup");
        logged("3");
        link.nsd.refuse = true;
        link.found(MAC);
        logged("IllegalStateException");
        link.nsd.refuse = false;
        link.found(MAC);
        link.nsd.resolved(0, at(PORT, "192.168.7.2"));
        link.expect("192.168.7.2", "Lookup after failures");
    }
    private static void logged(String reason) {
        check(Log.lines.size() == 1 && Log.lines.get(0).contains(reason), "A failed lookup must be logged once");
        check(!Log.lines.get(0).contains(MAC) && !Log.lines.get(0).contains("192.168."), "The log names the Mac");
        Log.lines.clear();
    }

    private static void ends() throws Exception {
        Link link = searching();
        Discovery old = link.discovery;
        link.found(MAC);
        link.stopDiscovery();
        link.nsd.resolved(0, at(PORT, "192.168.7.2"));
        link.expect(null, "Result after discovery stopped");
        old.onServiceFound(at(0, "192.168.7.2"));
        check(link.nsd.resolving.isEmpty(), "Lookup after discovery stopped");

        link = searching();
        link.found(MAC);
        link.discover(new Network());
        link.nsd.resolved(0, at(PORT, "192.168.7.2"));
        link.expect(null, "Result from the previous network");
        link.found(MAC);
        link.nsd.resolved(0, at(PORT, "192.168.7.3"));
        link.expect("192.168.7.3", "Lookup on the new network");

        link.found(MAC);
        active = new Link();
        link.nsd.resolved(0, at(PORT, "192.168.7.2"));
        link.expect(null, "Result for a replaced link");
        link.found(MAC);
        check(link.nsd.resolving.isEmpty(), "Lookup for a replaced link");
    }

    public static void main(String[] args) throws Exception {
        for (int sdk : new int[]{30, 33, 34}) {
            Build.VERSION.SDK_INT = sdk;
            finds();
            repeats();
            fails();
            ends();
        }
        System.out.println("Android Wi-Fi discovery, repeated and failed lookups, and stopped links passed");
    }
}

class Build { static class VERSION { static int SDK_INT; } }
class Network {}
class Log {
    static final List<String> lines = new ArrayList<>();
    static int w(String tag, String message) { lines.add(message); return 0; }
}
class NsdServiceInfo {
    private final String name;
    private final int port;
    private final InetAddress host;
    NsdServiceInfo(String name, int port, InetAddress host) { this.name = name; this.port = port; this.host = host; }
    String getServiceName() { return name; }
    int getPort() { return port; }
    InetAddress getHost() { return host; }
    List<InetAddress> getHostAddresses() {
        check34();
        return Arrays.asList(host);
    }
    private static void check34() { if (Build.VERSION.SDK_INT < 34) throw new NoSuchMethodError("getHostAddresses"); }
}

/** Like Android's, it refuses a listener that is still registered for anything else. */
class NsdManager {
    static final int PROTOCOL_DNS_SD = 1;
    interface DiscoveryListener {
        void onDiscoveryStarted(String type);
        void onDiscoveryStopped(String type);
        void onStartDiscoveryFailed(String type, int error);
        void onStopDiscoveryFailed(String type, int error);
        void onServiceFound(NsdServiceInfo service);
        void onServiceLost(NsdServiceInfo service);
    }
    interface ResolveListener {
        void onServiceResolved(NsdServiceInfo service);
        void onResolveFailed(NsdServiceInfo service, int error);
    }
    private final List<Object> listeners = new ArrayList<>();
    final List<ResolveListener> resolving = new ArrayList<>();
    boolean refuse;

    private void put(Object listener) {
        for (Object other : listeners) if (other == listener) throw new IllegalArgumentException("listener already in use");
        listeners.add(listener);
    }
    void discoverServices(String type, int protocol, DiscoveryListener listener) { put(listener); }
    void discoverServices(String type, int protocol, Network network, Executor executor, DiscoveryListener listener) { put(listener); }
    void stopServiceDiscovery(DiscoveryListener listener) {
        if (!listeners.remove(listener)) throw new IllegalArgumentException("listener not registered");
        listener.onDiscoveryStopped("");
    }
    void resolveService(NsdServiceInfo service, ResolveListener listener) {
        if (refuse) throw new IllegalStateException(service.getServiceName());
        put(listener);
        resolving.add(listener);
    }
    private ResolveListener take(int index) {
        ResolveListener listener = resolving.remove(index);
        listeners.remove(listener);
        return listener;
    }
    void resolved(int index, NsdServiceInfo service) { take(index).onServiceResolved(service); }
    void failed(int index, NsdServiceInfo service, int error) { take(index).onResolveFailed(service, error); }
}
