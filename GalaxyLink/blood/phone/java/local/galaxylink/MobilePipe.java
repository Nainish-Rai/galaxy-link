package local.galaxylink;

import android.content.Context;
import android.net.*;
import android.os.Build;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;

import javax.crypto.KeyAgreement;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.CertificateFactory;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Only rendezvous metadata leaves this process. User data stays inside Link's pinned TLS session. */
final class MobilePipe implements Runnable {
    interface Listener {
        boolean localConnected();
        void session(Socket socket) throws IOException;
    }

    private static final String ALIAS = "galaxylink.discovery";
    private final Context app;
    private final ConnectivityManager cm;
    private final Listener listener;
    private final ArrayBlockingQueue<Boolean> changed = new ArrayBlockingQueue<>(1);
    private volatile boolean stopped;
    private volatile String phase = "Preparing mobile fallback";
    private final ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
        public void onAvailable(Network n) { refresh(); }
        public void onLost(Network n) { refresh(); }
        public void onCapabilitiesChanged(Network n, NetworkCapabilities caps) { refresh(); }
        public void onLinkPropertiesChanged(Network n, LinkProperties props) { refresh(); }
    };

    MobilePipe(Context app, Listener listener) {
        this.app = app;
        this.listener = listener;
        cm = app.getSystemService(ConnectivityManager.class);
    }

    void start() { new Thread(this, "GalaxyLink-Mobile").start(); }
    void stop() { stopped = true; refresh(); }
    void refresh() { changed.offer(true); }
    String status() { return phase; }

    // A separate AndroidKeyStore key prevents reuse of the TLS signing identity for discovery.
    private static synchronized PrivateKey provision(Context app) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("EC", "AndroidKeyStore");
            gen.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_AGREE_KEY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1")).build());
            gen.generateKeyPair();
        }
        File dir = app.getExternalFilesDir(null);
        if (dir == null) throw new IOException();
        File tmp = new File(dir, "discovery.der.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(store.getCertificate(ALIAS).getPublicKey().getEncoded());
        }
        if (!tmp.renameTo(new File(dir, "discovery.der"))) throw new IOException();
        return (PrivateKey)store.getKey(ALIAS, null);
    }

    private byte[] sharedSecret(PrivateKey key) throws Exception {
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH", "AndroidKeyStore");
        agreement.init(key);
        try (InputStream in = app.getResources().openRawResource(R.raw.mac)) {
            agreement.doPhase(CertificateFactory.getInstance("X.509").generateCertificate(in).getPublicKey(), true);
        }
        byte[] secret = agreement.generateSecret();
        if (secret.length != 32) throw new GeneralSecurityException();
        return secret;
    }

    private boolean enabled() {
        return !stopped && Bridge.enabled(app, "sync") && Bridge.enabled(app, "mobile");
    }

    // No network request, process binding, or VPN bypass. Only the system default may be used.
    private Network eligible() {
        if (!enabled() || listener.localConnected()) return null;
        try {
            Network n = cm.getActiveNetwork();
            NetworkCapabilities c = n == null ? null : cm.getNetworkCapabilities(n);
            if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    && !c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return n;
        } catch (SecurityException ignored) {}
        return null;
    }

    @Override public void run() {
        if (Build.VERSION.SDK_INT < 31) {
            phase = "Mobile fallback needs Android 12 or later";
            return;
        }
        PrivateKey key = null;
        Attempt current = null;
        long next = 0;
        int delay = Core.backoff(Core.MOBILE, 0);
        try {
            try { cm.registerDefaultNetworkCallback(callback); }
            catch (RuntimeException ignored) { /* Periodic eligibility checks remain active. */ }
            while (!stopped) {
                if (key == null) {
                    try { key = provision(app); }
                    catch (Exception e) {
                        phase = "Mobile pairing key unavailable";
                        changed.poll(60, TimeUnit.SECONDS);
                        continue;
                    }
                }
                Network network = eligible();
                long now = SystemClock.elapsedRealtime();
                if (current != null && !current.network.equals(network)) {
                    current.cancel();
                    current = null;
                    next = 0;
                    delay = Core.backoff(Core.MOBILE, 0);
                }
                if (network == null) {
                    phase = !enabled() ? "Mobile fallback is off" : listener.localConnected()
                            ? "On standby · local connection active" : "Waiting for mobile data";
                    next = 0;
                    delay = Core.backoff(Core.MOBILE, 0);
                } else {
                    if (current != null && current.finished(now)) {
                        current.cancel();
                        if (current.direct && now - current.started > 60000) delay = Core.backoff(Core.MOBILE, 0);
                        next = now + delay * 1000L;
                        delay = Core.backoff(Core.MOBILE, delay);
                        current = null;
                        phase = "Direct connection unavailable · retrying";
                    }
                    if (current == null && now >= next) {
                        current = new Attempt(network, key);
                        new Thread(current, "GalaxyLink-Direct").start();
                    }
                    if (current != null) phase = current.state;
                }
                changed.poll(network == null ? 30 : 2, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        finally {
            if (current != null) current.cancel();
            try { cm.unregisterNetworkCallback(callback); } catch (RuntimeException ignored) {}
        }
    }

    private JSONArray addresses(Network network) throws IOException {
        LinkProperties props = cm.getLinkProperties(network);
        if (props == null) throw new IOException();
        JSONArray ips = new JSONArray();
        for (LinkAddress link : props.getLinkAddresses()) {
            InetAddress ip = link.getAddress();
            if (ip.isAnyLocalAddress() || ip.isLoopbackAddress() || ip.isLinkLocalAddress()
                    || ip.isMulticastAddress()) continue;
            if (ip instanceof Inet4Address || (ip.getAddress()[0] & 0xe0) == 0x20)
                ips.put(ip.getHostAddress().split("%", 2)[0]);
        }
        if (ips.length() == 0) throw new IOException();
        return ips;
    }

    private final class Attempt implements Runnable {
        final Network network;
        final PrivateKey key;
        final long started = SystemClock.elapsedRealtime();
        volatile String state = "Looking for your Mac on mobile data";
        volatile boolean cancelled, done, direct;
        volatile ServerSocket server;
        volatile Socket socket;
        volatile Process child;

        Attempt(Network network, PrivateKey key) { this.network = network; this.key = key; }

        boolean finished(long now) {
            Process process = child;
            return done || (process != null && !process.isAlive()) || (!direct && now - started > 90000);
        }

        void cancel() {
            cancelled = true;
            if (socket != null) try { socket.close(); } catch (IOException ignored) {}
            if (server != null) try { server.close(); } catch (IOException ignored) {}
            Process process = child;
            if (process != null && process.isAlive()) process.destroyForcibly();
        }

        void check() throws IOException {
            if (cancelled || !network.equals(eligible())) throw new IOException();
        }

        JSONArray resolve(String name) throws IOException {
            check();
            JSONArray ips = new JSONArray();
            // Resolve via Android's default resolver, so a change to VPN cannot be bypassed.
            for (InetAddress ip : InetAddress.getAllByName(name)) ips.put(ip.getHostAddress());
            check();
            return ips;
        }

        @Override public void run() {
            try {
                JSONArray signal = resolve("0.peerjs.com");
                JSONArray stun = resolve("stun.l.google.com");
                JSONArray ips = addresses(network);
                server = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[]{127, 0, 0, 1}));
                server.setSoTimeout(90000);
                check();
                File exe = new File(app.getApplicationInfo().nativeLibraryDir, "libgalaxyp2p.so");
                child = new ProcessBuilder(exe.getPath()).redirectError(new File("/dev/null")).start();
                check();
                new Thread(this::readState, "GalaxyLink-DirectState").start();
                byte[] secret = sharedSecret(key);
                try {
                    JSONObject config = new JSONObject().put("port", server.getLocalPort())
                            .put("net", Long.toUnsignedString(network.getNetworkHandle())).put("ips", ips).put("signal", signal).put("stun", stun)
                            .put("key", Base64.encodeToString(secret, Base64.NO_WRAP));
                    byte[] line = (config.toString() + "\n").getBytes(StandardCharsets.UTF_8);
                    try {
                        check();
                        OutputStream control = child.getOutputStream();
                        control.write(line);
                        control.flush(); // Deliberately keep stdin open for the lifetime of the worker.
                    } finally { Arrays.fill(line, (byte)0); }
                } finally { Arrays.fill(secret, (byte)0); }
                socket = server.accept();
                server.close();
                check();
                if (!socket.getInetAddress().isLoopbackAddress()) throw new IOException();
                socket.setTcpNoDelay(true);
                direct = true;
                state = "Securing direct connection";
                refresh();
                listener.session(socket);
            } catch (Exception ignored) {
                // No exception, network metadata, worker output, or key material is logged.
            } finally {
                cancel();
                done = true;
                refresh();
            }
        }

        private void readState() {
            try (BufferedReader input = new BufferedReader(new InputStreamReader(
                    child.getInputStream(), StandardCharsets.US_ASCII))) {
                String line;
                while (!cancelled && (line = input.readLine()) != null) {
                    switch (line) {
                        case "looking": state = "Looking for your Mac on mobile data"; break;
                        case "connecting": state = "Connecting directly to your Mac"; break;
                        case "direct": state = "Securing direct connection"; break;
                        case "failed": done = true; break;
                        default: continue;
                    }
                    refresh();
                }
            } catch (IOException ignored) {}
        }
    }
}
