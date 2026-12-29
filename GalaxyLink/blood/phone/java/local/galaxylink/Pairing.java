package local.galaxylink;

import android.content.Context;
import android.os.Build;
import android.provider.Settings;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;

/** The paired Mac's certificate. It is public, but only this app may choose it. */
final class Pairing {
    private static final String FILE = "mac.der";
    private static volatile byte[] known;

    /** The certificate to trust, or null before the first pairing. */
    static synchronized byte[] mac(Context c) {
        if (known != null) return known;
        try (InputStream in = new FileInputStream(new File(c.getFilesDir(), FILE))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] part = new byte[1024];
            for (int n; (n = in.read(part)) > 0 && out.size() < 8192;) out.write(part, 0, n);
            if (out.size() > 0) known = out.toByteArray();
        } catch (IOException none) { /* Not paired yet. */ }
        return known;
    }
    static boolean paired(Context c) { return mac(c) != null; }

    /** Trusts this Mac instead of any other, in one step. */
    static synchronized void keep(Context c, byte[] certificate) throws IOException {
        File next = new File(c.getFilesDir(), FILE + ".new");
        try (FileOutputStream out = new FileOutputStream(next)) {
            out.write(certificate);
            out.getFD().sync();
        }
        if (!next.renameTo(new File(c.getFilesDir(), FILE))) throw new IOException();
        known = certificate.clone();
        // Addresses belong to the Mac they were learned from.
        c.getSharedPreferences("network", Context.MODE_PRIVATE).edit().clear().apply();
        Link.restart(c);
    }

    static PairClient.Me me(Context c) throws Exception {
        KeyStore.PrivateKeyEntry key = Link.identity();
        X509Certificate certificate = (X509Certificate)key.getCertificate();
        return new PairClient.Me(PairClient.keys(key.getPrivateKey(), certificate), certificate, discovery(), name(c));
    }

    /** Before Android 12 mobile data is unavailable, so a key that nobody keeps takes its place. */
    private static byte[] discovery() throws Exception {
        if (Build.VERSION.SDK_INT >= 31) return MobilePipe.publicKey();
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"));
        return gen.generateKeyPair().getPublic().getEncoded();
    }

    /** What the Mac asks its owner about. `wire/pairing.blood` allows 48 bytes. */
    private static String name(Context c) {
        String own = Settings.Global.getString(c.getContentResolver(), Settings.Global.DEVICE_NAME);
        String name = own == null || own.trim().isEmpty() ? Build.MODEL : own.trim();
        while (name.getBytes(StandardCharsets.UTF_8).length > 48) name = name.substring(0, name.offsetByCodePoints(name.length(), -1)).trim();
        return name;
    }
}
