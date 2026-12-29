// The parts of `galaxyp2p` that must be C: hooks called by the patched libraries, the calls whose
// structs hold pointers, and P-256 key agreement through Mbed TLS. Policy lives here so that no
// address reaches a socket, or an ICE check, without passing it.
#include <arpa/inet.h>
#include <ifaddrs.h>
#include <mbedtls/ctr_drbg.h>
#include <mbedtls/ecdh.h>
#include <mbedtls/entropy.h>
#include <mbedtls/pk.h>
#include <mbedtls/platform_util.h>
#include <mbedtls/x509_crt.h>
#include <net/if.h>
#include <netdb.h>
#include <netinet/in.h>
#include <rtc/rtc.h>
#include <signal.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

#ifdef __ANDROID__
#include <android/multinetwork.h>
#endif

#define MAX_IPS 16

static struct sockaddr_storage supplied[MAX_IPS];
static int supplied_count = -1; // -1 on the Mac: enumerate one en* interface instead
static char pinned[MAX_IPS][INET6_ADDRSTRLEN];
static int pinned_count = -1; // -1 on the Mac: use the system resolver
static uint64_t network;      // the phone's cellular network, 0 when unknown

// Go's IP.IsGlobalUnicast() && !IP.IsPrivate(), which the previous helper used.
static bool public4(uint32_t ip) {
	return ip != 0 && ip != 0xffffffff && (ip >> 24) != 127 && (ip >> 28) != 14 &&
	       (ip >> 16) != 0xa9fe && (ip >> 24) != 10 && (ip >> 20) != 0xac1 && (ip >> 16) != 0xc0a8;
}

bool gl_ice_remote_ok(const struct sockaddr *sa) {
	if (sa->sa_family == AF_INET)
		return public4(ntohl(((const struct sockaddr_in *)sa)->sin_addr.s_addr));
	if (sa->sa_family != AF_INET6)
		return false;
	const struct in6_addr *a = &((const struct sockaddr_in6 *)sa)->sin6_addr;
	if (IN6_IS_ADDR_V4MAPPED(a)) {
		uint32_t v4;
		memcpy(&v4, a->s6_addr + 12, 4);
		return public4(ntohl(v4));
	}
	return !IN6_IS_ADDR_UNSPECIFIED(a) && !IN6_IS_ADDR_LOOPBACK(a) && !IN6_IS_ADDR_MULTICAST(a) &&
	       !IN6_IS_ADDR_LINKLOCAL(a) && (a->s6_addr[0] & 0xfe) != 0xfc;
}

// Called with a numeric address. 1 accepted, 0 refused.
int gl_supply_ip(const char *text) {
	if (supplied_count < 0)
		supplied_count = 0;
	if (supplied_count == MAX_IPS)
		return 0;
	struct sockaddr_storage *s = &supplied[supplied_count];
	memset(s, 0, sizeof(*s));
	if (inet_pton(AF_INET, text, &((struct sockaddr_in *)s)->sin_addr) == 1)
		s->ss_family = AF_INET;
	else if (inet_pton(AF_INET6, text, &((struct sockaddr_in6 *)s)->sin6_addr) == 1)
		s->ss_family = AF_INET6;
	else
		return 0;
	// Carrier NAT and private addresses still serve as a base for STUN.
	if (s->ss_family == AF_INET) {
		uint32_t ip = ntohl(((struct sockaddr_in *)s)->sin_addr.s_addr);
		if (ip == 0 || (ip >> 24) == 127 || (ip >> 28) == 14 || (ip >> 16) == 0xa9fe || ip == 0xffffffff)
			return 0;
	} else {
		const struct in6_addr *a = &((struct sockaddr_in6 *)s)->sin6_addr;
		if (IN6_IS_ADDR_UNSPECIFIED(a) || IN6_IS_ADDR_LOOPBACK(a) || IN6_IS_ADDR_MULTICAST(a) || IN6_IS_ADDR_LINKLOCAL(a))
			return 0;
	}
	supplied_count++;
	return 1;
}

int gl_pin_signal(const char *text) {
	struct in6_addr probe;
	if (pinned_count < 0)
		pinned_count = 0;
	if (pinned_count == MAX_IPS || strlen(text) >= INET6_ADDRSTRLEN ||
	    (inet_pton(AF_INET, text, &probe) != 1 && inet_pton(AF_INET6, text, &probe) != 1))
		return 0;
	strcpy(pinned[pinned_count++], text);
	return 1;
}

// Android uses only the platform's own addresses and DNS answers, even when there are none.
void gl_supplied_only(void) {
	if (supplied_count < 0) supplied_count = 0;
	if (pinned_count < 0) pinned_count = 0;
}

void gl_use_network(uint64_t handle) { network = handle; }

int gl_ice_supplied(struct sockaddr_storage *out, int max) {
	int n = supplied_count < max ? supplied_count : max;
	if (n > 0)
		memcpy(out, supplied, (size_t)n * sizeof(*out));
	return n;
}

#ifdef __APPLE__
static bool same_ip(const struct sockaddr *a, const struct sockaddr *b) {
	if (a->sa_family != b->sa_family)
		return false;
	return a->sa_family == AF_INET
	           ? ((const struct sockaddr_in *)a)->sin_addr.s_addr == ((const struct sockaddr_in *)b)->sin_addr.s_addr
	           : a->sa_family == AF_INET6 && memcmp(&((const struct sockaddr_in6 *)a)->sin6_addr,
	                                               &((const struct sockaddr_in6 *)b)->sin6_addr, 16) == 0;
}

// The address the kernel would send from. Connecting a UDP socket sends nothing.
static bool default_source(int family, struct sockaddr_storage *out) {
	struct sockaddr_storage to = {0};
	socklen_t len = family == AF_INET ? sizeof(struct sockaddr_in) : sizeof(struct sockaddr_in6);
	to.ss_family = (sa_family_t)family;
	if (family == AF_INET) {
		((struct sockaddr_in *)&to)->sin_port = htons(9);
		inet_pton(AF_INET, "192.0.2.1", &((struct sockaddr_in *)&to)->sin_addr);
	} else {
		((struct sockaddr_in6 *)&to)->sin6_port = htons(9);
		inet_pton(AF_INET6, "2001:db8::1", &((struct sockaddr_in6 *)&to)->sin6_addr);
	}
	int s = socket(family, SOCK_DGRAM, 0);
	if (s < 0)
		return false;
	socklen_t n = sizeof(*out);
	bool ok = connect(s, (struct sockaddr *)&to, len) == 0 && getsockname(s, (struct sockaddr *)out, &n) == 0;
	close(s);
	return ok;
}

static bool wired_or_wifi(const struct ifaddrs *i) {
	return i->ifa_addr && (i->ifa_flags & IFF_UP) && (i->ifa_flags & IFF_RUNNING) &&
	       strncmp(i->ifa_name, "en", 2) == 0 && strlen(i->ifa_name) >= 3 &&
	       (i->ifa_addr->sa_family == AF_INET ||
	        (i->ifa_addr->sa_family == AF_INET6 &&
	         !IN6_IS_ADDR_LINKLOCAL(&((struct sockaddr_in6 *)i->ifa_addr)->sin6_addr)));
}

// The en* interface carrying the default route, or else the first usable one. Never a VPN.
static bool pick_interface(char name[IFNAMSIZ]) {
	struct ifaddrs *all;
	if (getifaddrs(&all))
		return false;
	struct sockaddr_storage v4 = {0}, v6 = {0};
	default_source(AF_INET, &v4);
	default_source(AF_INET6, &v6);
	name[0] = 0;
	for (struct ifaddrs *i = all; i; i = i->ifa_next) {
		if (!wired_or_wifi(i))
			continue;
		bool preferred = same_ip(i->ifa_addr, (struct sockaddr *)&v4) || same_ip(i->ifa_addr, (struct sockaddr *)&v6);
		if (preferred || !name[0])
			strlcpy(name, i->ifa_name, IFNAMSIZ);
		if (preferred)
			break;
	}
	freeifaddrs(all);
	return name[0] != 0;
}

bool gl_ice_local_ok(const char *ifname, const struct sockaddr *sa) {
	char name[IFNAMSIZ];
	(void)sa;
	return pick_interface(name) && strcmp(name, ifname) == 0;
}

// Keep ICE off VPN and virtual interfaces, whatever the default route says.
bool gl_ice_scope_socket(int sock, int family) {
	char name[IFNAMSIZ];
	if (!pick_interface(name))
		return false;
	unsigned index = if_nametoindex(name);
	return index && (family == AF_INET6
	                     ? setsockopt(sock, IPPROTO_IPV6, IPV6_BOUND_IF, &index, sizeof(index))
	                     : setsockopt(sock, IPPROTO_IP, IP_BOUND_IF, &index, sizeof(index))) == 0;
}
#else
// Android reports addresses through gl_supply_ip, so interface enumeration is never consulted.
bool gl_ice_local_ok(const char *ifname, const struct sockaddr *sa) { (void)ifname; (void)sa; return false; }
// A handover to Wi-Fi or a VPN must not move an open socket onto the new network.
bool gl_ice_scope_socket(int sock, int family) {
	(void)family;
#ifdef __ANDROID__
	return supplied_count > 0 && network != 0 && android_setsocknetwork(network, sock) == 0;
#else
	(void)sock;
	return false;
#endif
}
#endif

// tcptransport.cpp is compiled with getaddrinfo renamed to this. TLS still verifies the hostname.
int gl_getaddrinfo(const char *host, const char *port, const struct addrinfo *hints, struct addrinfo **out) {
	if (pinned_count < 0)
		return getaddrinfo(host, port, hints, out);
	if (strcmp(host, "0.peerjs.com") != 0 || strcmp(port, "443") != 0)
		return EAI_NONAME;
	struct addrinfo numeric = {.ai_family = AF_UNSPEC, .ai_socktype = SOCK_STREAM, .ai_flags = AI_NUMERICHOST};
	struct addrinfo **tail = out;
	*out = NULL;
	for (int i = 0; i < pinned_count; i++)
		if (getaddrinfo(pinned[i], port, &numeric, tail) == 0)
			while (*tail)
				tail = &(*tail)->ai_next;
	return *out ? 0 : EAI_NONAME;
}

// The roots the operating system ships. No roots means every handshake fails.
int gl_load_roots(mbedtls_x509_crt *chain) {
#ifdef __APPLE__
	mbedtls_x509_crt_parse_file(chain, "/etc/ssl/cert.pem");
#else
	mbedtls_x509_crt_parse_path(chain, "/apex/com.android.conscrypt/cacerts");
	if (chain->version == 0)
		mbedtls_x509_crt_parse_path(chain, "/system/etc/security/cacerts");
#endif
	return chain->version == 0 ? MBEDTLS_ERR_X509_FILE_IO_ERROR : 0;
}

void gl_init(void) {
	signal(SIGPIPE, SIG_IGN);
	rtcSetThreadPoolSize(2);
}

int gl_ws_create(const char *url) {
	rtcWsConfiguration c = {.tcpConnectionTimeoutMs = 4000, .connectionTimeoutMs = 15000,
	                        .pingIntervalMs = -1, .maxMessageSize = 65536};
	return rtcCreateWebSocketEx(url, &c);
}

int gl_pc_create(const char *stun) {
	const char *servers[] = {stun};
	rtcConfiguration c = {.iceServers = servers, .iceServersCount = stun[0] ? 1 : 0,
	                      .certificateType = RTC_CERTIFICATE_ECDSA, .disableAutoNegotiation = true};
	return rtcCreatePeerConnection(&c);
}

// ECDH between the Mac's P-256 key and the phone's discovery key. 1 on success.
int gl_ecdh(const char *cert_path, const char *key_path, const uint8_t *peer, size_t peer_len, uint8_t *out, size_t out_len) {
	mbedtls_entropy_context entropy;
	mbedtls_ctr_drbg_context rng;
	mbedtls_pk_context mine, theirs;
	mbedtls_x509_crt cert;
	mbedtls_mpi z;
	mbedtls_ecp_group grp;
	mbedtls_ecp_point q;
	mbedtls_mpi d;
	int ok = 0;
	mbedtls_entropy_init(&entropy);
	mbedtls_ctr_drbg_init(&rng);
	mbedtls_pk_init(&mine);
	mbedtls_pk_init(&theirs);
	mbedtls_x509_crt_init(&cert);
	mbedtls_mpi_init(&z);
	mbedtls_mpi_init(&d);
	mbedtls_ecp_group_init(&grp);
	mbedtls_ecp_point_init(&q);
	if (out_len == 32 && mbedtls_ctr_drbg_seed(&rng, mbedtls_entropy_func, &entropy, NULL, 0) == 0 &&
	    mbedtls_x509_crt_parse_file(&cert, cert_path) == 0 &&
	    mbedtls_pk_parse_keyfile(&mine, key_path, NULL, mbedtls_ctr_drbg_random, &rng) == 0 &&
	    mbedtls_pk_parse_public_key(&theirs, peer, peer_len) == 0 &&
	    mbedtls_pk_can_do(&mine, MBEDTLS_PK_ECKEY) && mbedtls_pk_can_do(&theirs, MBEDTLS_PK_ECKEY) &&
	    mbedtls_pk_check_pair(&cert.pk, &mine, mbedtls_ctr_drbg_random, &rng) == 0 &&
	    mbedtls_ecp_export(mbedtls_pk_ec(mine), &grp, &d, NULL) == 0 && grp.id == MBEDTLS_ECP_DP_SECP256R1 &&
	    mbedtls_ecp_keypair_get_group_id(mbedtls_pk_ec(theirs)) == MBEDTLS_ECP_DP_SECP256R1 &&
	    mbedtls_ecp_export(mbedtls_pk_ec(theirs), NULL, NULL, &q) == 0 &&
	    mbedtls_ecp_check_pubkey(&grp, &q) == 0 &&
	    mbedtls_ecdh_compute_shared(&grp, &z, &q, &d, mbedtls_ctr_drbg_random, &rng) == 0 &&
	    mbedtls_mpi_write_binary(&z, out, 32) == 0)
		ok = 1;
	mbedtls_ecp_point_free(&q);
	mbedtls_ecp_group_free(&grp);
	mbedtls_mpi_free(&d);
	mbedtls_mpi_free(&z);
	mbedtls_x509_crt_free(&cert);
	mbedtls_pk_free(&theirs);
	mbedtls_pk_free(&mine);
	mbedtls_ctr_drbg_free(&rng);
	mbedtls_entropy_free(&entropy);
	return ok;
}
