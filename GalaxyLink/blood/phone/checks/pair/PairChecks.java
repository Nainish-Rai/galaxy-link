package local.galaxylink;

import com.google.zxing.*;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.*;
import java.security.spec.ECGenParameterSpec;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import javax.net.SocketFactory;
import javax.net.ssl.*;

/** The production phone code pairs with the production Mac code, over this Mac's own network. */
final class PairChecks {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static final class Mac implements AutoCloseable {
        final Path dir;
        final Process process;
        final BlockingQueue<String> said = new LinkedBlockingQueue<>();
        final PrintStream in;
        Mac(String program, Path dir, int life) throws IOException {
            this.dir = dir;
            int port;
            try (ServerSocket free = new ServerSocket(0)) { port = free.getLocalPort(); }
            process = new ProcessBuilder(program, dir.toString(), "" + port, "" + life).redirectError(ProcessBuilder.Redirect.INHERIT).start();
            in = new PrintStream(process.getOutputStream(), true);
            BufferedReader out = new BufferedReader(new InputStreamReader(process.getInputStream()));
            Thread t = new Thread(() -> { try { for (String s; (s = out.readLine()) != null;) said.add(s); } catch (IOException end) { /* Done. */ } });
            t.setDaemon(true);
            t.start();
        }
        String next(String prefix) throws InterruptedException {
            String s = said.poll(8, TimeUnit.SECONDS);
            check(s != null && s.startsWith(prefix), "wanted " + prefix + ", got " + s);
            return s.substring(prefix.length());
        }
        String code() throws InterruptedException { in.println("begin"); next("starting"); return next("code "); }
        @Override public void close() { process.destroyForcibly(); }
    }

    static KeyPair key() throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }
    static KeyStore.PrivateKeyEntry identity(Path keytool) throws Exception {
        Path store = Files.createTempFile("phone", ".p12");
        Files.delete(store);
        int done = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "a", "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=fake",
                "-keystore", store.toString(), "-storepass", "throwaway").redirectErrorStream(true).start().waitFor();
        check(done == 0, "keytool");
        KeyStore k = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) { k.load(in, "throwaway".toCharArray()); }
        Files.delete(store);
        return (KeyStore.PrivateKeyEntry)k.getEntry("a", new KeyStore.PasswordProtection("throwaway".toCharArray()));
    }
    static PairClient.Me me(KeyStore.PrivateKeyEntry id, byte[] discovery) throws Exception {
        X509Certificate c = (X509Certificate)id.getCertificate();
        return new PairClient.Me(PairClient.keys(id.getPrivateKey(), c), c, discovery, "Galaxy S25");
    }
    static PairClient.Problem problem(PairClient client, PairClient.Steps steps) {
        try { client.meet(SocketFactory.getDefault(), steps); } catch (PairClient.Failure f) { return f.problem; }
        return null;
    }

    public static void main(String[] args) throws Exception {
        String program = args[0];
        Path keytool = Paths.get(System.getProperty("java.home"), "bin", "keytool");
        reading(new File(args[1]));
        KeyStore.PrivateKeyEntry id = identity(keytool);
        byte[] discovery = key().getPublic().getEncoded();
        honest(program, id, discovery);
        refused(program, id, discovery);
        impostor(program, id, discovery);
        for (String other : new String[]{"", "hello", "https://example.com", "WIFI:S:home;;"}) check(PairClient.Offer.read(other) == null, other);
        System.out.println("Pairing checks passed");
        System.exit(0);
    }

    static void honest(String program, KeyStore.PrivateKeyEntry id, byte[] discovery) throws Exception {
        Path dir = Files.createTempDirectory("mac");
        try (Mac mac = new Mac(program, dir, 60000)) {
            mac.next("made");
            PairClient.Offer offer = PairClient.Offer.read(mac.code());
            check(offer != null, "own code");
            LinkedBlockingQueue<String> shown = new LinkedBlockingQueue<>();
            Thread owner = new Thread(() -> {
                try {
                    String asked = mac.next("ask "), here = shown.poll(5, TimeUnit.SECONDS);
                    check(asked.equals(here + "|Galaxy S25") && here.matches("\\d{3} \\d{3}"), asked + " / " + here);
                    check(!Files.exists(dir.resolve("phone.der")), "saved too early");
                    mac.in.println("yes");
                } catch (InterruptedException e) { throw new AssertionError(e); }
            });
            owner.start();
            PairClient.Paired done = new PairClient(offer, me(id, discovery)).meet(SocketFactory.getDefault(), shown::add);
            owner.join();
            mac.next("done Galaxy S25");
            mac.next("paired");
            check(Arrays.equals(done.certificate, Files.readAllBytes(dir.resolve("mac.der"))), "kept another Mac");
            check(Arrays.equals(id.getCertificate().getEncoded(), Files.readAllBytes(dir.resolve("phone.der"))), "saved another phone");
            check(Arrays.equals(discovery, Files.readAllBytes(dir.resolve("discovery.der"))), "saved another key");
            // Both sides now derive the same secret for mobile data.
            CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(done.certificate)).getPublicKey();
            check(problem(new PairClient(offer, me(id, discovery)), s -> {}) == PairClient.Problem.UNREACHABLE, "a used code still answers");
        }
    }

    static void refused(String program, KeyStore.PrivateKeyEntry id, byte[] discovery) throws Exception {
        Path dir = Files.createTempDirectory("mac");
        try (Mac mac = new Mac(program, dir, 60000)) {
            mac.next("made");
            PairClient.Offer offer = PairClient.Offer.read(mac.code());
            check(problem(new PairClient(offer, me(id, discovery)), s -> mac.in.println("no")) == PairClient.Problem.REFUSED, "no means no");
            mac.next("ask "); mac.next("expired");
            check(!Files.exists(dir.resolve("phone.der")), "saved a refused phone");
            // Leaving the phone's screen while the Mac is asking.
            offer = PairClient.Offer.read(mac.code());
            PairClient[] client = new PairClient[1];
            client[0] = new PairClient(offer, me(id, discovery));
            check(problem(client[0], s -> client[0].cancel()) == PairClient.Problem.REFUSED, "canceled");
            mac.next("ask "); mac.next("expired");
        }
    }

    /** Someone answers at the Mac's address with a certificate of their own. The secret must not leave the phone. */
    static void impostor(String program, KeyStore.PrivateKeyEntry id, byte[] discovery) throws Exception {
        KeyStore.PrivateKeyEntry fake = identity(Paths.get(System.getProperty("java.home"), "bin", "keytool"));
        String code;
        try (Mac mac = new Mac(program, Files.createTempDirectory("mac"), 60000)) { mac.next("made"); code = mac.code(); }
        PairClient.Offer offer = PairClient.Offer.read(code);
        KeyStore k = KeyStore.getInstance("PKCS12");
        k.load(null, null);
        k.setEntry("a", fake, new KeyStore.PasswordProtection("x".toCharArray()));
        KeyManagerFactory keys = KeyManagerFactory.getInstance("PKIX");
        keys.init(k, "x".toCharArray());
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        context.init(keys.getKeyManagers(), null, null);
        try (SSLServerSocket server = (SSLServerSocket)context.getServerSocketFactory().createServerSocket(offer.port)) {
            SSLParameters p = server.getSSLParameters();
            p.setApplicationProtocols(new String[]{"galaxylink-pair/1"});
            server.setSSLParameters(p);
            FutureTask<Integer> heard = new FutureTask<>(() -> {
                try (Socket s = server.accept()) { return s.getInputStream().readAllBytes().length; } catch (IOException closed) { return 0; }
            });
            new Thread(heard).start();
            check(problem(new PairClient(offer, me(id, discovery)), s -> { throw new AssertionError("asked"); }) == PairClient.Problem.UNTRUSTED, "trusted an impostor");
            check(heard.get(5, TimeUnit.SECONDS) == 0, "told an impostor something");
        }
    }

    // What a camera sees: the Mac's own picture of the code, turned, tilted, small, dim and noisy.
    static void reading(File png) throws Exception {
        BufferedImage code = ImageIO.read(png);
        String want = null;
        int read = 0, tried = 0;
        QrReader reader = new QrReader();
        StringBuilder missed = new StringBuilder();
        for (double turn : new double[]{0, 8, 90, 135, 180, 263}) for (double size : new double[]{0.28, 0.4, 0.8}) for (int light : new int[]{255, 120}) {
            BufferedImage view = new BufferedImage(1280, 960, BufferedImage.TYPE_BYTE_GRAY);
            Graphics2D g = view.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setColor(new Color(40, 40, 40));
            g.fillRect(0, 0, 1280, 960);
            double s = 960 * size / code.getWidth();
            AffineTransform t = AffineTransform.getTranslateInstance(640, 480);
            t.rotate(Math.toRadians(turn));
            t.shear(0.06, 0);
            t.scale(s, s * 0.94);
            t.translate(-code.getWidth() / 2.0, -code.getHeight() / 2.0);
            g.drawImage(code, t, null);
            g.dispose();
            // Rows as a camera delivers them: wider than the picture, with noise.
            byte[] pixels = ((java.awt.image.DataBufferByte)view.getRaster().getDataBuffer()).getData(), frame = new byte[1344 * 960];
            Random noise = new Random(7);
            for (int y = 0; y < 960; y++) for (int x = 0; x < 1280; x++)
                frame[y * 1344 + x] = (byte)Math.max(0, Math.min(255, (pixels[y * 1280 + x] & 255) * light / 255 + (int)(noise.nextGaussian() * 9)));
            String got = reader.read(frame, 1280, 960, 1344);
            tried++;
            if (got == null) missed.append(turn).append("°/").append(size).append("/").append(light).append(" "); else { read++; if (want == null) want = got; check(got.equals(want), "misread"); }
        }
        check(want != null && PairClient.Offer.read(want) != null, "the Mac's picture is not a pairing code");
        check(read == tried, "read " + read + " of " + tried + " views, not " + missed);
        check(reader.read(new byte[1280 * 960], 1280, 960, 1280) == null, "read nothing as something");
        System.out.println("Read the Mac's code in " + read + " camera views");
    }
}
