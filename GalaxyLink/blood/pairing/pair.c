// Network.framework, Security and file calls for pairing. It has its own listener and callbacks, so
// nothing here can loosen the pinned listeners in tlslink/nw.c.
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>
#include <Network/Network.h>
#include <Security/Security.h>
#include <arpa/inet.h>
#include <ifaddrs.h>
#include <net/if.h>
#include <netinet/in.h>

extern void gl_pair_listener(uint64_t id, uint32_t state);
extern void gl_pair_accept(uint64_t listener, nw_connection_t conn);
extern void gl_pair_conn(uint64_t id, uint32_t state);
extern void gl_pair_read(uint64_t id, const uint8_t *data, size_t n, bool ended);

// The Mac's own identity.

static CFDictionaryRef ec_attributes(bool secret) {
    int bits = 256;
    CFNumberRef size = CFNumberCreate(NULL, kCFNumberIntType, &bits);
    const void *names[] = {kSecAttrKeyType, kSecAttrKeySizeInBits, kSecAttrKeyClass};
    const void *values[] = {kSecAttrKeyTypeECSECPrimeRandom, size, kSecAttrKeyClassPrivate};
    CFDictionaryRef out = CFDictionaryCreate(NULL, names, values, secret ? 3 : 2, &kCFTypeDictionaryKeyCallBacks,
                                             &kCFTypeDictionaryValueCallBacks);
    CFRelease(size);
    return out;
}

// A new P-256 key as an uncompressed point followed by the scalar. It never enters the keychain.
bool gl_pair_key(uint8_t *out, size_t cap) {
    CFDictionaryRef attrs = ec_attributes(false);
    SecKeyRef key = SecKeyCreateRandomKey(attrs, NULL);
    CFDataRef raw = key ? SecKeyCopyExternalRepresentation(key, NULL) : NULL;
    bool ok = raw && (size_t)CFDataGetLength(raw) == cap;
    if (ok) CFDataGetBytes(raw, CFRangeMake(0, (CFIndex)cap), out);
    if (raw) CFRelease(raw);
    if (key) CFRelease(key);
    CFRelease(attrs);
    return ok;
}

// An ECDSA-SHA256 signature in DER. Returns its length, or 0.
uint64_t gl_pair_sign(const uint8_t *key, size_t k, const uint8_t *data, size_t n, uint8_t *out, size_t cap) {
    CFDataRef raw = CFDataCreate(NULL, key, (CFIndex)k);
    CFDataRef message = CFDataCreate(NULL, data, (CFIndex)n);
    CFDictionaryRef attrs = ec_attributes(true);
    SecKeyRef secret = SecKeyCreateWithData(raw, attrs, NULL);
    CFDataRef made = secret ? SecKeyCreateSignature(secret, kSecKeyAlgorithmECDSASignatureMessageX962SHA256, message, NULL) : NULL;
    size_t length = made ? (size_t)CFDataGetLength(made) : 0;
    if (length > cap) length = 0;
    if (length) CFDataGetBytes(made, CFRangeMake(0, (CFIndex)length), out);
    if (made) CFRelease(made);
    if (secret) CFRelease(secret);
    CFRelease(attrs);
    CFRelease(message);
    CFRelease(raw);
    return length;
}

// Creates the app's folder for this user only, or confirms that it is.
bool gl_pair_folder(const char *path) {
    if (mkdir(path, 0700) && errno != EEXIST) return false;
    struct stat s;
    if (lstat(path, &s) || !S_ISDIR(s.st_mode) || s.st_uid != getuid()) return false;
    return !(s.st_mode & 077) || !chmod(path, 0700);
}

// Replaces `path` in one step with a file only this user can read.
bool gl_pair_save(const char *path, const uint8_t *data, size_t n) {
    char next[1100];
    if ((size_t)snprintf(next, sizeof next, "%s.new", path) >= sizeof next) return false;
    unlink(next);
    int fd = open(next, O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0600);
    if (fd < 0) return false;
    size_t at = 0;
    while (at < n) {
        ssize_t wrote = write(fd, data + at, n - at);
        if (wrote < 0 && errno == EINTR) continue;
        if (wrote <= 0) break;
        at += (size_t)wrote;
    }
    bool ok = at == n && !fsync(fd);
    ok = !close(fd) && ok && !rename(next, path);
    if (!ok) unlink(next);
    return ok;
}

bool gl_pair_exists(const char *path) { return !access(path, F_OK); }

// The phone's only certificate, if it has a P-256 key. Its key is proven by the handshake. Whether
// this phone may pair is decided later, from the one-time secret.
static CFDataRef single_leaf(sec_protocol_metadata_t meta) {
    __block int count = 0;
    __block CFDataRef out = NULL;
    if (!meta) return NULL;
    sec_protocol_metadata_access_peer_certificate_chain(meta, ^(sec_certificate_t c) {
        if (++count > 1) return;
        SecCertificateRef leaf = sec_certificate_copy_ref(c);
        SecKeyRef key = leaf ? SecCertificateCopyKey(leaf) : NULL;
        CFDataRef point = key ? SecKeyCopyExternalRepresentation(key, NULL) : NULL;
        CFDictionaryRef about = key ? SecKeyCopyAttributes(key) : NULL;
        CFTypeRef type = about ? CFDictionaryGetValue(about, kSecAttrKeyType) : NULL;
        if (type && CFEqual(type, kSecAttrKeyTypeECSECPrimeRandom) && point && CFDataGetLength(point) == 65) out = SecCertificateCopyData(leaf);
        if (about) CFRelease(about);
        if (point) CFRelease(point);
        if (key) CFRelease(key);
        if (leaf) CFRelease(leaf);
    });
    if (count != 1 && out) {
        CFRelease(out);
        out = NULL;
    }
    return out;
}

// Listens on every IPv4 address, for as long as a code is on the screen.
nw_listener_t gl_pair_listen(sec_identity_t identity, uint16_t port, const char *protocol, uint64_t id) {
    nw_parameters_t params = nw_parameters_create_secure_tcp(
        ^(nw_protocol_options_t tls) {
            sec_protocol_options_t sec = nw_tls_copy_sec_protocol_options(tls);
            sec_protocol_options_set_min_tls_protocol_version(sec, tls_protocol_version_TLSv13);
            sec_protocol_options_set_max_tls_protocol_version(sec, tls_protocol_version_TLSv13);
            sec_protocol_options_set_local_identity(sec, identity);
            sec_protocol_options_set_peer_authentication_required(sec, true);
            sec_protocol_options_set_tls_tickets_enabled(sec, false);
            sec_protocol_options_set_tls_resumption_enabled(sec, false);
            sec_protocol_options_add_tls_application_protocol(sec, protocol);
            sec_protocol_options_set_verify_block(sec, ^(sec_protocol_metadata_t meta, sec_trust_t peer,
                                                         sec_protocol_verify_complete_t done) {
                (void)peer;
                CFDataRef leaf = single_leaf(meta);
                done(leaf != NULL);
                if (leaf) CFRelease(leaf);
            }, dispatch_get_main_queue());
            sec_release(sec);
        },
        ^(nw_protocol_options_t tcp) { nw_tcp_options_set_no_delay(tcp, true); });
    nw_protocol_stack_t stack = nw_parameters_copy_default_protocol_stack(params);
    nw_protocol_options_t ip = nw_protocol_stack_copy_internet_protocol(stack);
    nw_ip_options_set_version(ip, nw_ip_version_4);
    nw_release(ip);
    nw_release(stack);
    char text[8];
    snprintf(text, sizeof text, "%u", port);
    nw_endpoint_t local = nw_endpoint_create_host("0.0.0.0", text);
    nw_parameters_set_local_endpoint(params, local);
    nw_parameters_set_reuse_local_address(params, true);
    nw_release(local);
    nw_listener_t listener = nw_listener_create(params);
    nw_release(params);
    if (!listener) return NULL;
    nw_listener_set_queue(listener, dispatch_get_main_queue());
    nw_listener_set_state_changed_handler(listener, ^(nw_listener_state_t state, nw_error_t error) {
        (void)error;
        gl_pair_listener(id, (uint32_t)state);
    });
    nw_listener_set_new_connection_handler(listener, ^(nw_connection_t conn) { gl_pair_accept(id, conn); });
    nw_listener_start(listener);
    return listener;
}

void gl_pair_unlisten(nw_listener_t listener) {
    nw_listener_cancel(listener);
    nw_release(listener);
}

void gl_pair_start(nw_connection_t conn, uint64_t id) {
    nw_retain(conn);
    nw_connection_set_queue(conn, dispatch_get_main_queue());
    nw_connection_set_state_changed_handler(conn, ^(nw_connection_state_t state, nw_error_t error) {
        (void)error;
        gl_pair_conn(id, (uint32_t)state);
    });
    nw_connection_start(conn);
}

void gl_pair_refuse(nw_connection_t conn) { nw_connection_force_cancel(conn); }

// Sends what is still queued and a proper goodbye first, but never waits for long.
void gl_pair_close(nw_connection_t conn, bool graceful) {
    if (!graceful) {
        nw_connection_force_cancel(conn);
        nw_release(conn);
        return;
    }
    nw_connection_send(conn, NULL, NW_CONNECTION_FINAL_MESSAGE_CONTEXT, true, ^(nw_error_t error) {
        (void)error;
        nw_connection_cancel(conn);
    });
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 3 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
        nw_connection_force_cancel(conn);
        nw_release(conn);
    });
}

// Copies the certificate of a finished TLS 1.3 session that settled on `protocol`. 0 for any other.
uint64_t gl_pair_peer(nw_connection_t conn, const char *protocol, uint8_t *out, size_t cap) {
    nw_protocol_definition_t tls = nw_protocol_copy_tls_definition();
    nw_protocol_metadata_t meta = nw_connection_copy_protocol_metadata(conn, tls);
    nw_release(tls);
    if (!meta) return 0;
    sec_protocol_metadata_t sec = nw_tls_copy_sec_protocol_metadata(meta);
    const char *got = sec ? sec_protocol_metadata_get_negotiated_protocol(sec) : NULL;
    bool ok = got && !strcmp(got, protocol) &&
              sec_protocol_metadata_get_negotiated_tls_protocol_version(sec) == tls_protocol_version_TLSv13;
    CFDataRef leaf = ok ? single_leaf(sec) : NULL;
    size_t n = leaf ? (size_t)CFDataGetLength(leaf) : 0;
    if (n > cap) n = 0;
    if (n) CFDataGetBytes(leaf, CFRangeMake(0, (CFIndex)n), out);
    if (leaf) CFRelease(leaf);
    if (sec) sec_release(sec);
    nw_release(meta);
    return n;
}

void gl_pair_receive(nw_connection_t conn, uint64_t id) {
    nw_connection_receive(conn, 1, 4096, ^(dispatch_data_t data, nw_content_context_t context, bool complete,
                                           nw_error_t error) {
        (void)context;
        const void *bytes = NULL;
        size_t n = 0;
        dispatch_data_t map = data ? dispatch_data_create_map(data, &bytes, &n) : NULL;
        gl_pair_read(id, bytes, n, complete || error || !n);
        if (map) dispatch_release(map);
    });
}

void gl_pair_send(nw_connection_t conn, const uint8_t *data, size_t n) {
    dispatch_data_t copy = dispatch_data_create(data, n, NULL, DISPATCH_DATA_DESTRUCTOR_DEFAULT);
    nw_connection_send(conn, copy, NW_CONNECTION_DEFAULT_STREAM_CONTEXT, false, ^(nw_error_t error) { (void)error; });
    dispatch_release(copy);
}

// IPv4 addresses a phone on the same network could reach, in host order.
uint64_t gl_pair_hosts(uint32_t *out, size_t cap) {
    struct ifaddrs *all = NULL;
    size_t n = 0;
    if (getifaddrs(&all)) return 0;
    for (struct ifaddrs *a = all; a && n < cap; a = a->ifa_next) {
        if (!a->ifa_addr || a->ifa_addr->sa_family != AF_INET || !(a->ifa_flags & IFF_UP)) continue;
        if (a->ifa_flags & (IFF_LOOPBACK | IFF_POINTOPOINT)) continue;
        out[n++] = ntohl(((struct sockaddr_in *)a->ifa_addr)->sin_addr.s_addr);
    }
    freeifaddrs(all);
    return n;
}
