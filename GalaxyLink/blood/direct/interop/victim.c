// The offering side with the vendored library and a permissive address policy, so that the DTLS
// checks can be attacked over loopback.
#include <mbedtls/x509_crt.h>
#include <netdb.h>
#include <rtc/rtc.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>
// permissive address policy so everything stays on loopback; nothing about DTLS is changed
bool gl_ice_remote_ok(const struct sockaddr *s) { return true; }
bool gl_ice_local_ok(const char *n, const struct sockaddr *s) { return false; }
bool gl_ice_scope_socket(int s, int f) { return true; }
int gl_ice_supplied(struct sockaddr_storage *o, int m) {
	struct sockaddr_in *a = (void *)o;
	memset(a, 0, sizeof *a);
	a->sin_family = AF_INET;
	a->sin_addr.s_addr = htonl(0x7f000001);
	return 1;
}
int gl_getaddrinfo(const char *h, const char *p, const struct addrinfo *i, struct addrinfo **o) {
	return EAI_NONAME;
}
int gl_load_roots(mbedtls_x509_crt *c) { return -1; }
static void st(int pc, rtcState s, void *p) { fprintf(stderr, "[victim] peer connection state %d\n", s); }
static void op(int id, void *p) {
	fprintf(stderr, "[victim] DATA CHANNEL OPEN\n");
	rtcSendMessage(id, "inner-tls-bytes", 15);
}
static void ms(int id, const char *m, int n, void *p) {
	fprintf(stderr, "[victim] received %.*s\n", n < 0 ? -n - 1 : n, m);
}
int main(void) {
	rtcConfiguration c = {.certificateType = RTC_CERTIFICATE_ECDSA, .disableAutoNegotiation = true};
	int pc = rtcCreatePeerConnection(&c);
	rtcSetStateChangeCallback(pc, st);
	int dc = rtcCreateDataChannel(pc, "galaxylink");
	rtcSetOpenCallback(dc, op);
	rtcSetMessageCallback(dc, ms);
	rtcSetLocalDescription(pc, "offer");
	sleep(1);
	static char b[65536];
	rtcGetLocalDescription(pc, b, sizeof b);
	FILE *f = fopen("offer.sdp", "w");
	fputs(b, f);
	fclose(f);
	while (access("answer.ok", F_OK))
		usleep(50000);
	f = fopen("answer.sdp", "r");
	size_t n = fread(b, 1, sizeof b - 1, f);
	b[n] = 0;
	fprintf(stderr, "[victim] set_remote %d\n", rtcSetRemoteDescription(pc, b, "answer"));
	sleep(9);
	return 0;
}
