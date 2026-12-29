package local.galaxylink;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.*;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import org.json.JSONObject;
import javax.net.ssl.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.UUID;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Three authenticated channels. Only the route selected by the paired Mac carries user data. */
@SuppressWarnings("deprecation")
final class Link implements Runnable {
    private static final int PORT = 49387, LIMIT = 128 * 1024;
    // Only enable longer heartbeat deadlines if both ends speak this version.
    private static final String IDLE_PROTOCOL = "galaxylink-idle/1";
    private static final byte[] PONG = "{\"kind\":\"pong\"}\n".getBytes(StandardCharsets.UTF_8);
    private static final String ALIAS = "galaxylink.phone.tls";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Link active;
    private final Context app;
    private final SharedPreferences prefs;
    private final ConnectivityManager networks;
    private final NsdManager nsd;
    private final ArrayBlockingQueue<Boolean> wake = new ArrayBlockingQueue<>(1);
    private volatile String state = "Preparing secure connection";
    private volatile Socket socket;
    private static final UUID SERVICE = UUID.fromString("11c62fd2-4135-4a9c-8c9f-a60bd7424d00");
    private volatile Channel selected;
    private final MobilePipe mobile;
    private volatile BlePipe radio;
    private volatile int radioGeneration;
    private volatile Socket bluetooth;
    private volatile boolean nearby;
    private volatile String radioState = "Starting Bluetooth";
    private volatile Network boundNetwork;
    private final ConnectivityManager.NetworkCallback watch = new ConnectivityManager.NetworkCallback() {
        public void onAvailable(Network n) { wake.offer(true); }
        public void onLost(Network n) {
            if (n.equals(boundNetwork)) {
                Socket open = socket;
                if (open != null) close(open);
            }
            wake.offer(true);
        }
    };
    private volatile InetAddress discovered;
    private String name;
    private volatile SSLSocketFactory tls;
    private Discovery discovery;

    private Link(Context app) {
        this.app = app;
        prefs = app.getSharedPreferences("network", Context.MODE_PRIVATE);
        networks = app.getSystemService(ConnectivityManager.class);
        nsd = app.getSystemService(NsdManager.class);
        mobile = new MobilePipe(app, new MobilePipe.Listener() {
            public boolean localConnected() {
                return active != Link.this || tls == null || nearby || hadWiFi;
            }

            public void session(Socket socket) throws IOException {
                Link.this.session(socket, Medium.MOBILE);
            }
        });
    }

    static synchronized void start(Context context) {
        if (active == null) {
            active = new Link(context.getApplicationContext());
            new Thread(active, "GalaxyLink-WiFi").start();
        }
    }

    static synchronized void stop() {
        Link old = active;
        active = null;
        if (old != null) {
            old.wake.offer(true);
            old.mobile.stop();
            old.shutdownRadio();
            Socket open = old.socket;
            if (open != null) new Thread(() -> close(open), "GalaxyLink-Stop").start();
            MAIN.post(() -> Bridge.stateChanged(old.app));
        }
    }

    static void retry() {
        Link link = active;
        if (link != null) {
            link.wake.offer(true);
            link.refreshRadio();
            link.mobile.refresh();
        }
    }

    static boolean connected() {
        return sessionKey()!=null;
    }

    static boolean nearby() {
        Link link = active;
        return link != null && link.nearby;
    }

    static String transportName() {
        Link link = active;
        Channel route = link == null ? null : link.selected;
        if (route == null) return "";
        switch (route.medium) {
            case MOBILE: return "Mobile data";
            case BLE: return "Bluetooth";
            default: return "Wi-Fi";
        }
    }

    // Identity only. Even a reconnect on the same medium gets a new channel.
    static Object sessionKey() {
        Link link = active;
        Channel channel = link == null ? null : link.selected;
        return channel == null ? null : channel.identity;
    }

    static String status() {
        Link link = active;
        if (link == null) return "Paused";
        Channel route = link.selected;
        if (route == null) return link.state;
        switch (route.medium) {
            case MOBILE: return "Connected over mobile data";
            case BLE: return "Connected over Bluetooth";
            default: return "Connected over Wi-Fi";
        }
    }

    static String mobileStatus() {
        Link link = active;
        if (link == null) return "Mobile fallback paused";
        if (!Bridge.enabled(link.app, "mobile")) return "Mobile fallback is off";
        Channel route = link.selected;
        if (route != null && route.medium == Medium.MOBILE) return "Connected directly over mobile data";
        return link.mobile.status();
    }

    static String radioStatus() {
        Link link = active;
        if (link == null) return "Bluetooth paused";
        if (!Bridge.enabled(link.app,"bluetooth")) return "Bluetooth fallback is off";
        if (link.nearby) return "Mac nearby · Bluetooth connected";
        if (!bluetoothAllowed(link.app)) return "Allow Nearby devices to use Bluetooth";
        return link.radioState;
    }

    static boolean bluetoothAllowed(Context c) {
        return Build.VERSION.SDK_INT >= 31 &&
            c.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == 0 &&
            c.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) == 0;
    }

    private synchronized void shutdownRadio() {
        BlePipe previous = radio;
        radio = null;
        ++radioGeneration;
        if (previous != null) previous.stop();
        Socket open = bluetooth;
        bluetooth = null;
        if (open != null) close(open);
        nearby = false;
        mobile.refresh();
    }

    private synchronized void refreshRadio() {
        if (active != this || tls == null) return;
        if (!Bridge.enabled(app,"bluetooth") || !bluetoothAllowed(app)) {
            shutdownRadio();
            return;
        }
        if (radio != null) return;
        final int generation = ++radioGeneration;
        BlePipe pipe = new BlePipe(app, SERVICE, new BlePipe.Listener() {
            public void onState(String state) { if (generation == radioGeneration) radioState = state; }
            public void onReady(Socket pipeSocket) {
                synchronized (Link.this) {
                    if (active != Link.this || generation != radioGeneration) { close(pipeSocket); return; }
                    Socket previous = bluetooth;
                    bluetooth = pipeSocket;
                    if (previous != null) close(previous);
                }
                new Thread(() -> {
                    try (Socket raw = pipeSocket) {
                        session(raw, Medium.BLE);
                    } catch (IOException | RuntimeException ignored) {
                        if (bluetooth == pipeSocket) radioState = "Retrying Bluetooth";
                    } finally {
                        synchronized (Link.this) {
                            if (bluetooth == pipeSocket) { nearby = false; bluetooth = null; mobile.refresh(); }
                        }
                    }
                },"GalaxyLink-Bluetooth").start();
            }
        });
        radio = pipe;
        pipe.start();
    }

    static boolean send(JSONObject message) {
        Link link = active;
        Channel route = link == null ? null : link.selected;
        byte[] bytes = frame(message);
        if (route == null || bytes == null) return false;
        if (route.queue.offer(bytes)) return true;
        Bridge.retrySnapshot(link.app, message.optString("kind"));
        return false;
    }

    private static byte[] frame(JSONObject message) {
        String text = message.toString();
        // Android's JSONObject escapes '/' in base64. Only normalize the
        // fixed webcam schema, whose fields have no backslashes.
        if (text != null && "webcamFrame".equals(message.opt("kind"))) text = text.replace("\\/", "/");
        if (text == null || text.length() > LIMIT) return null;
        byte[] bytes = (text + "\n").getBytes(StandardCharsets.UTF_8);
        return bytes.length <= LIMIT + 1 ? bytes : null;
    }

    // Pin the entire image to one authenticated session. Reserve room for regular
    // notifications, text and pongs instead of filling the writer queue with pixels.
    static final class ImageRoute {
        private final Link owner = active;
        private final Channel channel = owner == null ? null : owner.selected;
        boolean current() { return channel != null && owner == active && owner.selected == channel; }
        boolean bluetooth() { return channel != null && channel.medium == Medium.BLE; }
        boolean wifi() { return channel != null && channel.medium == Medium.WIFI; }
        boolean sendChunk(JSONObject message, java.util.function.BooleanSupplier activeCopy) throws InterruptedException {
            byte[] bytes = frame(message);
            if (bytes == null) return false;
            for (int n = 0; n < 500 && activeCopy.getAsBoolean(); n++) {
                if (channel.queue.size() < 3) return channel.queue.offer(bytes);
                Thread.sleep(10);
            }
            return false;
        }
    }

    private void setState(String next) {
        state = next;
    }

    private static void close(Socket s) {
        try { s.close(); } catch (IOException ignored) {}
    }

    // Only the public certificate leaves AndroidKeyStore. Serialize first-run generation
    // across rapid pause/resume cycles so an existing identity is never overwritten.
    private static synchronized KeyStore.PrivateKeyEntry identity() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("EC", "AndroidKeyStore");
            gen.initialize(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_NONE).build());
            gen.generateKeyPair();
        }
        return (KeyStore.PrivateKeyEntry)store.getEntry(ALIAS, null);
    }

    private void prepare() throws Exception {
        KeyStore.PrivateKeyEntry key = identity();
        X509Certificate phone = (X509Certificate)key.getCertificate();
        File dir = app.getExternalFilesDir(null);
        if (dir != null) {
            File tmp = new File(dir, "tls-phone.der.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(phone.getEncoded()); }
            if (!tmp.renameTo(new File(dir, "tls-phone.der"))) throw new IOException();
        }
        byte[] pin;
        try (InputStream in = app.getResources().openRawResource(R.raw.mac)) {
            pin = readPin(in);
        }
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(pin);
        StringBuilder label = new StringBuilder("GalaxyLink-");
        for (int i = 0; i < 6; i++) label.append(String.format(java.util.Locale.ROOT, "%02x", digest[i]));
        name = label.toString();

        X509KeyManager client = new X509KeyManager() {
            public String chooseClientAlias(String[] types, Principal[] issuers, Socket socket) { return ALIAS; }
            public String[] getClientAliases(String type, Principal[] issuers) { return new String[]{ALIAS}; }
            public String chooseServerAlias(String type, Principal[] issuers, Socket socket) { return null; }
            public String[] getServerAliases(String type, Principal[] issuers) { return null; }
            public PrivateKey getPrivateKey(String alias) { return ALIAS.equals(alias) ? key.getPrivateKey() : null; }
            public X509Certificate[] getCertificateChain(String alias) {
                return ALIAS.equals(alias) ? new X509Certificate[]{phone} : null;
            }
        };
        X509TrustManager server = new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            public void checkClientTrusted(X509Certificate[] chain, String auth) throws CertificateException {
                throw new CertificateException();
            }
            public void checkServerTrusted(X509Certificate[] chain, String auth) throws CertificateException {
                if (chain == null || chain.length == 0 || !MessageDigest.isEqual(chain[0].getEncoded(), pin))
                    throw new CertificateException("Unpaired Mac");
                chain[0].checkValidity();
            }
        };
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        context.init(new KeyManager[]{client}, new TrustManager[]{server}, null);
        tls = context.getSocketFactory();
    }

    // Restrict both discovered and cached addresses to a directly connected Wi-Fi subnet.
    private boolean local(Network wifi, InetAddress address) {
        if (!(address instanceof Inet4Address) || !address.isSiteLocalAddress()) return false;
        LinkProperties props = networks.getLinkProperties(wifi);
        if (props != null) for (LinkAddress a : props.getLinkAddresses()) {
            if (a.getAddress() instanceof Inet4Address && a.getPrefixLength() > 0
                    && !a.getAddress().equals(address)
                    && new IpPrefix(a.getAddress(), a.getPrefixLength()).contains(address)) return true;
        }
        return false;
    }

    private Network wifi() {
        for (Network n : networks.getAllNetworks()) {
            NetworkCapabilities caps = networks.getNetworkCapabilities(n);
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return n;
        }
        return null;
    }

    private final class Discovery implements NsdManager.DiscoveryListener, NsdManager.ResolveListener {
        final Network wifi;
        volatile boolean ended;
        Discovery(Network wifi) { this.wifi = wifi; }
        public void onDiscoveryStarted(String type) {}
        public void onDiscoveryStopped(String type) { ended = true; }
        public void onStartDiscoveryFailed(String type, int error) { ended = true; }
        public void onStopDiscoveryFailed(String type, int error) { ended = true; }
        public void onServiceLost(NsdServiceInfo service) {}
        public void onResolveFailed(NsdServiceInfo service, int error) {}
        public void onServiceFound(NsdServiceInfo service) {
            if (active != Link.this || ended || !name.equalsIgnoreCase(service.getServiceName())) return;
            try { nsd.resolveService(service, this); } catch (RuntimeException ignored) {}
        }
        public void onServiceResolved(NsdServiceInfo service) {
            if (active != Link.this || ended || service.getPort() != PORT) return;
            Iterable<InetAddress> addresses = Build.VERSION.SDK_INT >= 34
                    ? service.getHostAddresses() : Arrays.asList(service.getHost());
            for (InetAddress address : addresses) {
                if (local(wifi, address)) {
                    discovered = address;
                    wake.offer(true);
                    break;
                }
            }
        }
    }

    private void stopDiscovery() {
        if (discovery == null) return;
        discovery.ended = true;
        try { nsd.stopServiceDiscovery(discovery); } catch (RuntimeException ignored) {}
        discovery = null;
    }

    private void discover(Network wifi) {
        if (discovery != null && !discovery.ended && discovery.wifi.equals(wifi)) return;
        stopDiscovery();
        discovery = new Discovery(wifi);
        try {
            if (Build.VERSION.SDK_INT >= 33)
                nsd.discoverServices("_galaxylink._tcp.", NsdManager.PROTOCOL_DNS_SD, wifi, Runnable::run, discovery);
            else nsd.discoverServices("_galaxylink._tcp.", NsdManager.PROTOCOL_DNS_SD, discovery);
        } catch (RuntimeException ignored) { discovery = null; }
    }

    @Override public void run() {
        int delay = 1;
        mobile.start();
        boolean watching = false;
        try {
            networks.registerNetworkCallback(new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), watch);
            watching = true;
        } catch (RuntimeException ignored) { /* Timed retries still work. */ }
        try {
            while (active == this) {
                boolean noNetwork = false;
                try {
                    if (tls == null) { prepare(); mobile.refresh(); }
                    refreshRadio();
                    Network network = wifi();
                    if (network == null) {
                        noNetwork = true;
                        stopDiscovery();
                        setState("Waiting for your Mac");
                    } else {
                        discover(network);
                        setState("Looking for your Mac");
                        LinkedHashSet<InetAddress> targets = new LinkedHashSet<>();
                        if (discovered != null) targets.add(discovered);
                        for (String ip : new String[]{prefs.getString("verified", ""), BuildSeed.HOST}) {
                            if (InetAddresses.isNumericAddress(ip)) targets.add(InetAddresses.parseNumericAddress(ip));
                        }
                        for (InetAddress target : targets) {
                            if (active != this || !local(network, target)) continue;
                            try (Socket raw = network.getSocketFactory().createSocket()) {
                                boundNetwork = network;
                                socket = raw;
                                if (active != this) break;
                                raw.connect(new InetSocketAddress(target, PORT), 2500);
                                raw.setTcpNoDelay(true);
                                session(raw, Medium.WIFI);
                            } catch (IOException | RuntimeException ignored) {
                                // Sleep, lost Wi-Fi and address changes cause ordinary disconnects.
                            } finally { socket = null; boundNetwork = null; }
                            if (hadWiFi) {
                                hadWiFi = false;
                                mobile.refresh();
                                delay = 1;
                                setState("Reconnecting");
                                break;
                            }
                        }
                    }
                } catch (Exception ignored) {
                    setState(tls == null ? "Could not prepare device identity" : "Waiting for local network access");
                }
                if (active != this) break;
                // Network callbacks, Retry and stop all wake this wait. Keep a
                // safety check in case the OS loses a callback after sleep.
                int wait = watching && noNetwork ? 300 : delay;
                delay = wake.poll(wait, TimeUnit.SECONDS) != null ? 1 : Math.min(15, delay * 2);
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        finally {
            stopDiscovery();
            mobile.stop();
            shutdownRadio();
            try { networks.unregisterNetworkCallback(watch); } catch (RuntimeException ignored) {}
        }
    }

    private volatile boolean hadWiFi;
    private enum Medium { WIFI, BLE, MOBILE }
    private static final class Channel {
        final Object identity = new Object();
        final Medium medium;
        final ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(32);
        boolean continuity, v2;
        String pairingAddress = "";
        Channel(Medium medium) { this.medium = medium; }

        // Main thread only. Promotion can arrive before the old channel's
        // demotion. Record the handshake on its own authenticated channel even
        // if that channel cannot carry user messages yet.
        void probe(Object supported, Object version, String address) {
            if (supported != null) continuity = Boolean.TRUE.equals(supported);
            if (version != null) v2 = Boolean.TRUE.equals(version);
            if (address != null) pairingAddress = address;
        }
    }

    static boolean supportsContinuity() {
        Link link = active;
        Channel channel = link == null ? null : link.selected;
        return channel != null && channel.continuity;
    }
    static boolean supportsV2() {
        Link link = active;
        Channel channel = link == null ? null : link.selected;
        return channel != null && channel.continuity && channel.v2;
    }
    static String pairingAddress() {
        Link link = active;
        Channel channel = link == null ? null : link.selected;
        return channel == null ? "" : channel.pairingAddress;
    }

    // The sockets preserve order independently. A delayed demotion or disconnect
    // must not clear a newer or higher-priority authenticated session.
    private final Channel[] primary = new Channel[Medium.values().length];
    private synchronized void route(Channel source, boolean enabled) {
        if (active != this) return;
        int index = source.medium.ordinal();
        if (enabled) primary[index] = source;
        else if (primary[index] == source) primary[index] = null;
        Channel next = null;
        for (Channel channel : primary) {
            if (channel != null) { next = channel; break; }
        }
        Channel previous = selected;
        selected = next;
        BlePipe pipe = radio;
        if (pipe != null && nearby) pipe.setStandby(bluetooth, next != null && next.medium == Medium.WIFI);
        if (previous == next) return;
        MAIN.post(() -> { if (active == this) Bridge.stateChanged(app); });
    }

    private void session(Socket raw, Medium medium) throws IOException {
        boolean ble = medium == Medium.BLE, cellular = medium == Medium.MOBILE;
        raw.setSoTimeout(ble || cellular ? 16000 : 6000);
        try (SSLSocket stream = (SSLSocket)tls.createSocket(raw, raw.getInetAddress().getHostAddress(), raw.getPort(), true)) {
            stream.setEnabledProtocols(new String[]{"TLSv1.3"});
            if (!cellular) {
                SSLParameters params = stream.getSSLParameters();
                params.setApplicationProtocols(new String[]{IDLE_PROTOCOL});
                stream.setSSLParameters(params);
            }
            stream.startHandshake();
            if (active != this) return;
            boolean idle = !cellular && IDLE_PROTOCOL.equals(stream.getApplicationProtocol());
            stream.setSoTimeout(cellular ? 35000 : idle ? 34000 : ble ? 23000 : 18000);
            Channel channel = new Channel(medium);
            OutputStream output = stream.getOutputStream();
            Thread writer = new Thread(() -> {
                try {
                    while (active == this) {
                        output.write(channel.queue.take());
                        output.flush();
                    }
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                catch (IOException e) { close(raw); }
            }, "GalaxyLink-" + medium + "-Write");
            writer.start();
            try {
                BoundedFrameReader input = new BoundedFrameReader(stream.getInputStream(), LIMIT);
                while (active == this && (!ble || bluetooth == raw)) {
                    JSONObject message = new JSONObject(input.read());
                    switch (message.optString("kind")) {
                        case "ping":
                            if (!channel.queue.offer(PONG)) throw new IOException();
                            break;
                        case "route":
                            if (ble) {
                                synchronized (this) {
                                    if (bluetooth != raw) return;
                                    nearby = true;
                                }
                            }
                            else if (!cellular && !hadWiFi) {
                                hadWiFi = true;
                                stopDiscovery();
                                prefs.edit().putString("verified", raw.getInetAddress().getHostAddress()).apply();
                            }
                            if (!cellular) mobile.refresh();
                            else if (raw.isClosed() || nearby || hadWiFi || !Bridge.enabled(app, "mobile")) return;
                            route(channel, message.getBoolean("active"));
                            break;
                        default:
                            MAIN.post(() -> {
                                if (active != this) return;
                                if ("probe".equals(message.opt("kind")))
                                    channel.probe(message.opt("continuity"),message.opt("v2"),message.optString("pairingAddress",null));
                                if (selected == channel) Bridge.receive(app,message);
                            });
                    }
                }
            } catch (org.json.JSONException e) { throw new IOException("Invalid frame"); }
            finally {
                writer.interrupt();
                route(channel, false);
            }
        }
    }

    private static byte[] readPin(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int n; (n = in.read(buffer)) != -1; ) {
            if (out.size() + n > LIMIT) throw new IOException("Pin too large");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }
}
