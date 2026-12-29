// Network.framework and Security take blocks. This file only turns them into plain calls on the
// main queue. Every decision, including the TLS policy, is made in tlslink.blood.
#include <string.h>
#include <Network/Network.h>
#include <Security/Security.h>
#include <arpa/inet.h>
#include <ifaddrs.h>
#include <net/if.h>
#include <netinet/in.h>

extern void gl_link_tls(sec_protocol_options_t options, sec_identity_t identity);
extern bool gl_link_verify(const uint8_t *leaf, size_t n);
extern void gl_link_listener(uint64_t id, uint32_t state);
extern void gl_link_accept(uint64_t listener, nw_connection_t conn);
extern void gl_link_conn(uint64_t id, uint32_t state);
extern void gl_link_read(uint64_t id, const uint8_t *data, size_t n, bool ended);
extern void gl_link_sent(uint64_t id, bool ok);

// The caller takes the public point from the certificate, so the pair must be shown to match.
static bool belongs(SecCertificateRef cert, SecKeyRef secret) {
    static const uint8_t probe[] = "Galaxy Link identity";
    CFDataRef message = CFDataCreate(NULL, probe, sizeof probe);
    SecKeyRef open = SecCertificateCopyKey(cert);
    SecKeyAlgorithm how = kSecKeyAlgorithmECDSASignatureMessageX962SHA256;
    CFDataRef signature = SecKeyCreateSignature(secret, how, message, NULL);
    bool ok = open && signature && SecKeyVerifySignature(open, how, message, signature, NULL);
    if (signature) CFRelease(signature);
    if (open) CFRelease(open);
    CFRelease(message);
    return ok;
}

// The key is an uncompressed EC point followed by the private scalar (ANSI X9.63). Both objects
// live in this process only.
sec_identity_t gl_nw_identity(const uint8_t *der, size_t n, const uint8_t *key, size_t k) {
    sec_identity_t out = NULL;
    CFDataRef cert_data = CFDataCreate(NULL, der, (CFIndex)n);
    CFMutableDataRef key_data = CFDataCreateMutable(NULL, (CFIndex)k);
    CFDataAppendBytes(key_data, key, (CFIndex)k);
    const void *names[] = {kSecAttrKeyType, kSecAttrKeyClass};
    const void *values[] = {kSecAttrKeyTypeECSECPrimeRandom, kSecAttrKeyClassPrivate};
    CFDictionaryRef attrs = CFDictionaryCreate(NULL, names, values, 2, &kCFTypeDictionaryKeyCallBacks,
                                               &kCFTypeDictionaryValueCallBacks);
    SecCertificateRef cert = SecCertificateCreateWithData(NULL, cert_data);
    SecKeyRef secret = SecKeyCreateWithData(key_data, attrs, NULL);
    SecIdentityRef identity = cert && secret && belongs(cert, secret) ? SecIdentityCreate(NULL, cert, secret) : NULL;
    if (identity) {
        out = sec_identity_create(identity);
        CFRelease(identity);
    }
    if (secret) CFRelease(secret);
    if (cert) CFRelease(cert);
    memset_s(CFDataGetMutableBytePtr(key_data), k, 0, k);
    CFRelease(attrs);
    CFRelease(key_data);
    CFRelease(cert_data);
    return out;
}

// Copies the uncompressed public point of a P-256 certificate.
bool gl_nw_point(const uint8_t *der, size_t n, uint8_t *out, size_t cap) {
    bool ok = false;
    CFDataRef data = CFDataCreate(NULL, der, (CFIndex)n);
    SecCertificateRef cert = SecCertificateCreateWithData(NULL, data);
    SecKeyRef key = cert ? SecCertificateCopyKey(cert) : NULL;
    CFDataRef point = key ? SecKeyCopyExternalRepresentation(key, NULL) : NULL;
    if (point && (size_t)CFDataGetLength(point) == cap) {
        CFDataGetBytes(point, CFRangeMake(0, (CFIndex)cap), out);
        ok = true;
    }
    if (point) CFRelease(point);
    if (key) CFRelease(key);
    if (cert) CFRelease(cert);
    CFRelease(data);
    return ok;
}

static bool verify_leaf(SecCertificateRef leaf) {
    CFDataRef der = leaf ? SecCertificateCopyData(leaf) : NULL;
    bool ok = der && gl_link_verify(CFDataGetBytePtr(der), (size_t)CFDataGetLength(der));
    if (der) CFRelease(der);
    return ok;
}

// True when the peer's first certificate is the pinned one. This reads the raw chain and never
// evaluates trust, because an evaluation can fetch URLs named by an unpaired peer's certificate.
static bool peer_pinned(sec_protocol_metadata_t meta) {
    __block bool seen = false, ok = false;
    if (meta) {
        sec_protocol_metadata_access_peer_certificate_chain(meta, ^(sec_certificate_t c) {
            if (seen) return;
            seen = true;
            SecCertificateRef leaf = sec_certificate_copy_ref(c);
            ok = verify_leaf(leaf);
            if (leaf) CFRelease(leaf);
        });
    }
    return ok;
}

// Runs during the handshake, before anything is delivered.
void gl_nw_require_verify(sec_protocol_options_t options) {
    sec_protocol_options_set_verify_block(options, ^(sec_protocol_metadata_t meta, sec_trust_t peer,
                                                     sec_protocol_verify_complete_t done) {
        (void)peer;
        done(peer_pinned(meta));
    }, dispatch_get_main_queue());
}

// The same check on the finished session. Returns the TLS version, or 0 unless the peer
// presented a certificate that passed.
uint32_t gl_nw_session(nw_connection_t conn) {
    nw_protocol_definition_t tls = nw_protocol_copy_tls_definition();
    nw_protocol_metadata_t meta = nw_connection_copy_protocol_metadata(conn, tls);
    nw_release(tls);
    if (!meta) return 0;
    sec_protocol_metadata_t sec = nw_tls_copy_sec_protocol_metadata(meta);
    bool ok = peer_pinned(sec);
    uint32_t version = sec && ok ? (uint32_t)sec_protocol_metadata_get_negotiated_tls_protocol_version(sec) : 0;
    if (sec) sec_release(sec);
    nw_release(meta);
    return version;
}

// Whether the handshake settled on `protocol`. Peers that offered none negotiate nothing.
bool gl_nw_negotiated(nw_connection_t conn, const char *protocol) {
    nw_protocol_definition_t tls = nw_protocol_copy_tls_definition();
    nw_protocol_metadata_t meta = nw_connection_copy_protocol_metadata(conn, tls);
    nw_release(tls);
    if (!meta) return false;
    sec_protocol_metadata_t sec = nw_tls_copy_sec_protocol_metadata(meta);
    const char *got = sec ? sec_protocol_metadata_get_negotiated_protocol(sec) : NULL;
    bool same = got && strcmp(got, protocol) == 0;
    if (sec) sec_release(sec);
    nw_release(meta);
    return same;
}

nw_listener_t gl_nw_listen(sec_identity_t identity, uint16_t port, bool loopback, uint64_t id) {
    nw_parameters_t params = nw_parameters_create_secure_tcp(
        ^(nw_protocol_options_t tls) {
            sec_protocol_options_t sec = nw_tls_copy_sec_protocol_options(tls);
            gl_link_tls(sec, identity);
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
    nw_endpoint_t local = nw_endpoint_create_host(loopback ? "127.0.0.1" : "0.0.0.0", text);
    nw_parameters_set_local_endpoint(params, local);
    nw_release(local);
    nw_listener_t listener = nw_listener_create(params);
    nw_release(params);
    if (!listener) return NULL;
    nw_listener_set_queue(listener, dispatch_get_main_queue());
    nw_listener_set_state_changed_handler(listener, ^(nw_listener_state_t state, nw_error_t error) {
        (void)error;
        gl_link_listener(id, (uint32_t)state);
    });
    nw_listener_set_new_connection_handler(listener, ^(nw_connection_t conn) { gl_link_accept(id, conn); });
    nw_listener_start(listener);
    return listener;
}

void gl_nw_unlisten(nw_listener_t listener) {
    nw_listener_cancel(listener);
    nw_release(listener);
}

void gl_nw_start(nw_connection_t conn, uint64_t id) {
    nw_retain(conn);
    nw_connection_set_queue(conn, dispatch_get_main_queue());
    nw_connection_set_state_changed_handler(conn, ^(nw_connection_state_t state, nw_error_t error) {
        (void)error;
        gl_link_conn(id, (uint32_t)state);
    });
    nw_connection_start(conn);
}

// A connection that was never started.
void gl_nw_refuse(nw_connection_t conn) { nw_connection_force_cancel(conn); }

// Graceful close sends close_notify, but never outlives an unresponsive peer.
void gl_nw_close(nw_connection_t conn, bool graceful) {
    if (graceful) {
        nw_connection_cancel(conn);
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 5 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
            nw_connection_force_cancel(conn);
            nw_release(conn);
        });
    } else {
        nw_connection_force_cancel(conn);
        nw_release(conn);
    }
}

void gl_nw_read(nw_connection_t conn, uint64_t id) {
    nw_connection_receive(conn, 1, 65536, ^(dispatch_data_t data, nw_content_context_t context,
                                            bool complete, nw_error_t error) {
        (void)context;
        const void *bytes = NULL;
        size_t n = 0;
        dispatch_data_t map = data ? dispatch_data_create_map(data, &bytes, &n) : NULL;
        gl_link_read(id, bytes, n, complete || error || !n);
        if (map) dispatch_release(map);
    });
}

void gl_nw_send(nw_connection_t conn, uint64_t id, const uint8_t *data, size_t n) {
    dispatch_data_t copy = dispatch_data_create(data, n, NULL, DISPATCH_DATA_DESTRUCTOR_DEFAULT);
    nw_connection_send(conn, copy, NW_CONNECTION_DEFAULT_STREAM_CONTEXT, false, ^(nw_error_t error) {
        gl_link_sent(id, error == NULL);
    });
    dispatch_release(copy);
}

static uint32_t ipv4(nw_endpoint_t endpoint) {
    if (!endpoint) return 0;
    uint32_t out = 0;
    if (nw_endpoint_get_type(endpoint) == nw_endpoint_type_address) {
        const struct sockaddr *a = nw_endpoint_get_address(endpoint);
        if (a && a->sa_family == AF_INET) out = ntohl(((const struct sockaddr_in *)a)->sin_addr.s_addr);
    }
    nw_release(endpoint);
    return out;
}

// Host byte order, 0 when unknown.
uint32_t gl_nw_remote(nw_connection_t conn) { return ipv4(nw_connection_copy_endpoint(conn)); }
uint32_t gl_nw_local(nw_connection_t conn) {
    nw_path_t path = nw_connection_copy_current_path(conn);
    if (!path) return 0;
    nw_endpoint_t local = nw_path_copy_effective_local_endpoint(path);
    nw_release(path);
    return ipv4(local);
}

// Fills address, netmask pairs for the IPv4 interfaces that are up. Returns the words written.
uint64_t gl_nw_nets(uint32_t *out, size_t cap) {
    struct ifaddrs *all = NULL;
    size_t n = 0;
    if (getifaddrs(&all)) return 0;
    for (struct ifaddrs *a = all; a && n + 2 <= cap; a = a->ifa_next) {
        if (!a->ifa_addr || !a->ifa_netmask || a->ifa_addr->sa_family != AF_INET || !(a->ifa_flags & IFF_UP)) continue;
        out[n++] = ntohl(((struct sockaddr_in *)a->ifa_addr)->sin_addr.s_addr);
        out[n++] = ntohl(((struct sockaddr_in *)a->ifa_netmask)->sin_addr.s_addr);
    }
    freeifaddrs(all);
    return n;
}

void gl_nw_release_identity(sec_identity_t identity) { sec_release(identity); }
