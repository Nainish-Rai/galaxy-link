# Security

## Report a problem

Please use [private vulnerability reporting](https://github.com/Nainish-Rai/galaxy-link/security/advisories/new), not a public issue. Only the newest release gets fixes.

## How devices trust each other

- The Mac makes its own P-256 key and certificate the first time it opens. The phone keeps its key in Android Keystore.
- The QR code holds the hash of the Mac's certificate, a one-time secret and the Mac's local address. The phone accepts only the certificate with that hash.
- Both sides prove they know the secret, and the proof covers both certificates. Both screens then show six digits, and the Mac's owner has to click **Pair**.
- A code works once, for two minutes. Three wrong attempts withdraw it.
- After pairing, every connection uses TLS 1.3 with those two certificates. Pairing a new phone ends the old one's access.

The protocol is described at the top of [pairing.blood](GalaxyLink/blood/wire/pairing.blood).

## Known limits

- Blood, the language Galaxy Link is written in, is an early pre-alpha, and its cryptography has not been audited. Galaxy Link uses Blood's SHA-256, HMAC, HKDF and random numbers for pairing and for finding the other device over mobile data. It does not use Blood's TLS: connections use Apple's Network.framework, Android's TLS and, for mobile data, Mbed TLS.
- The Mac app is signed with the project's own certificate. It is not notarized by Apple, sandboxed or built with Hardened Runtime.
- The Mac's private key is a file in `~/Library/Application Support/Galaxy Link` that only your user account can read. Other software running as you could read it.
- Clipboard filters skip common codes and passwords, but can miss some. Text inside pictures is not checked.
- With mobile data on, PeerJS and Google STUN see connection metadata such as IP addresses. They don't see content.
- The project has its own attack tests, but no outside review.

## Check a download

Each release lists SHA-256 checksums. The certificates are:

| File | Certificate |
| --- | --- |
| Mac app | SHA-1 `560BD3B4A9FB75B69B306FCCF544DF6EC5A938D5` |
| Android app | SHA-256 `a89ad28c5a3c42ecd87b8d18d9bd1513795bd0b5bf355895a5df4bab2f8c3d2c` |
