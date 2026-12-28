package local.galaxylink;

import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import javax.net.SocketFactory;
import javax.net.ssl.*;

/**
 * Meets the Mac whose code was scanned. `wire/pairing.blood` owns every message and proof. This
 * keeps the TLS session, which accepts only the certificate that the code names.
 */
final class PairClient {
    private static final String PROTOCOL = "galaxylink-pair/1";
    private static final int LINE = 2048, CONNECT_MS = 3000, HELLO_MS = 8000, ANSWER_MS = 125_000;

    enum Problem { UNREACHABLE, REFUSED, UNTRUSTED }
    static final class Failure extends Exception {
        final Problem problem;
        Failure(Problem problem) { this.problem = problem; }
    }

    static final class Offer {
        final String text;
        final byte[] mac;
        final int port;
        final List<InetAddress> hosts;
        private Offer(String text, byte[] mac, int port, List<InetAddress> hosts) {
            this.text = text; this.mac = mac; this.port = port; this.hosts = hosts;
        }
        /** Null for a code that is not a Galaxy Link Mac's. */
        static Offer read(String text) {
            Core.Reply r = Core.call(Core.PAIR_SCAN, text);
            if (!r.flag()) return null;
            byte[] mac = r.bytes();
            int port = (int)r.number();
            List<InetAddress> hosts = new ArrayList<>();
            for (long n = r.number(); n > 0; n--) {
                try { hosts.add(InetAddress.getByAddress(r.bytes())); } catch (UnknownHostException impossible) { return null; }
            }
            return mac.length == 32 && !hosts.isEmpty() ? new Offer(text, mac, port, hosts) : null;
        }
    }

    /** This phone: the TLS identity it will always use, and its public discovery key. */
    static final class Me {
        final X509KeyManager keys;
        final byte[] hash, discovery;
        final String name;
        Me(X509KeyManager keys, X509Certificate certificate, byte[] discovery, String name) throws GeneralSecurityException {
            this.keys = keys;
            hash = MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded());
            this.discovery = discovery;
            this.name = name;
        }
    }

    interface Steps {
        /** The Mac is asking its owner. Show the same digits here. */
        void compare(String digits);
    }
    static final class Paired {
        final byte[] certificate;
        final String mac;
        Paired(byte[] certificate, String mac) { this.certificate = certificate; this.mac = mac; }
    }

    private final Offer offer;
    private final Me me;
    private volatile Socket open;
    private volatile boolean canceled;

    PairClient(Offer offer, Me me) { this.offer = offer; this.me = me; }

    void cancel() {
        canceled = true;
        Socket s = open;
        if (s != null) try { s.close(); } catch (IOException ignored) {}
    }

    /** Blocks until the owner answers on the Mac. */
    Paired meet(SocketFactory network, Steps steps) throws Failure {
        boolean reached = false;
        for (InetAddress host : offer.hosts) {
            if (canceled) break;
            Socket raw = null;
            try {
                raw = network.createSocket();
                open = raw;
                raw.connect(new InetSocketAddress(host, offer.port), CONNECT_MS);
                raw.setTcpNoDelay(true);
                raw.setSoTimeout(HELLO_MS);
                reached = true;
                return talk(raw, host, steps);
            } catch (SSLHandshakeException untrusted) {
                throw new Failure(Problem.UNTRUSTED);
            } catch (IOException next) {
                // Only an address that never answered is worth passing over. The code works once.
                if (reached) throw new Failure(Problem.REFUSED);
            } catch (GeneralSecurityException impossible) {
                throw new Failure(Problem.REFUSED);
            } finally {
                open = null;
                if (raw != null) try { raw.close(); } catch (IOException ignored) {}
            }
        }
        throw new Failure(Problem.UNREACHABLE);
    }

    private Paired talk(Socket raw, InetAddress host, Steps steps) throws IOException, GeneralSecurityException, Failure {
        byte[][] seen = new byte[1][];
        X509TrustManager only = new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            public void checkClientTrusted(X509Certificate[] chain, String auth) throws CertificateException { throw new CertificateException(); }
            public void checkServerTrusted(X509Certificate[] chain, String auth) throws CertificateException {
                if (chain == null || chain.length != 1) throw new CertificateException("Unexpected Mac");
                byte[] der = chain[0].getEncoded();
                try {
                    if (!MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(der), offer.mac))
                        throw new CertificateException("Not the Mac in the code");
                } catch (NoSuchAlgorithmException impossible) { throw new CertificateException(impossible); }
                chain[0].checkValidity();
                seen[0] = der;
            }
        };
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        context.init(new KeyManager[]{me.keys}, new TrustManager[]{only}, null);
        try (SSLSocket tls = (SSLSocket)context.getSocketFactory().createSocket(raw, host.getHostAddress(), offer.port, true)) {
            tls.setEnabledProtocols(new String[]{"TLSv1.3"});
            SSLParameters params = tls.getSSLParameters();
            params.setApplicationProtocols(new String[]{PROTOCOL});
            tls.setSSLParameters(params);
            tls.startHandshake();
            if (seen[0] == null || !PROTOCOL.equals(tls.getApplicationProtocol())) throw new Failure(Problem.UNTRUSTED);
            byte[] claim = Core.call(Core.PAIR_CLAIM, offer.text, me.hash, me.discovery, me.name).bytes();
            if (claim.length == 0) throw new Failure(Problem.REFUSED);
            tls.getOutputStream().write(claim);
            tls.getOutputStream().flush();
            InputStream in = new BufferedInputStream(tls.getInputStream(), LINE);
            while (!canceled) {
                Core.Reply answer = Core.call(Core.PAIR_ANSWER, offer.text, me.hash, me.discovery, me.name, line(in));
                switch ((int)answer.number()) {
                    case 1:
                        raw.setSoTimeout(ANSWER_MS);
                        steps.compare(Core.call(Core.PAIR_CODE, offer.text, me.hash, me.discovery, me.name).text());
                        break;
                    case 2: return new Paired(seen[0], answer.text());
                    default: throw new Failure(Problem.REFUSED);
                }
            }
            throw new Failure(Problem.REFUSED);
        }
    }

    private static byte[] line(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int b; (b = in.read()) != '\n';) {
            if (b < 0 || out.size() >= LINE) throw new EOFException();
            out.write(b);
        }
        return out.toByteArray();
    }

    /** One fixed client identity, as `Link` presents it later. */
    static X509KeyManager keys(PrivateKey key, X509Certificate certificate) {
        final String alias = "phone";
        return new X509KeyManager() {
            public String chooseClientAlias(String[] types, Principal[] issuers, Socket socket) { return alias; }
            public String[] getClientAliases(String type, Principal[] issuers) { return new String[]{alias}; }
            public String chooseServerAlias(String type, Principal[] issuers, Socket socket) { return null; }
            public String[] getServerAliases(String type, Principal[] issuers) { return null; }
            public PrivateKey getPrivateKey(String name) { return alias.equals(name) ? key : null; }
            public X509Certificate[] getCertificateChain(String name) { return alias.equals(name) ? new X509Certificate[]{certificate} : null; }
        };
    }
}
