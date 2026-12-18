package main

import (
	"bufio"
	"bytes"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"encoding/json"
	"fmt"
	"io"
	"math/big"
	"net"
	"strings"
	"testing"
	"time"
)

func testIdentity(t *testing.T, id int64) tls.Certificate {
	t.Helper()
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	template := &x509.Certificate{
		SerialNumber: big.NewInt(id), NotBefore: time.Now().Add(-time.Hour),
		NotAfter: time.Now().Add(time.Hour), KeyUsage: x509.KeyUsageDigitalSignature,
		IPAddresses: []net.IP{net.ParseIP("127.0.0.1")},
	}
	der, err := x509.CreateCertificate(rand.Reader, template, template, &key.PublicKey, key)
	if err != nil {
		t.Fatal(err)
	}
	leaf, err := x509.ParseCertificate(der)
	if err != nil {
		t.Fatal(err)
	}
	return tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key, Leaf: leaf}
}

func TestFrames(t *testing.T) {
	for _, tc := range []struct {
		in    string
		phone bool
		want  string
	}{
		{`{"kind":"connected"}`, true, ""},
		{`{"kind":"route","active":true}`, true, ""},
		{`{"kind":"route","active":true}`, false, ""},
		{`{"kind":"wifi","enabled":false}`, true, ""},
		{`{"kind":"wifi","enabled":false}`, false, "wifi"},
		{`{"kind":"wifi","enabled":"false"}`, false, ""},
		{`{"kind":"wifi"}`, false, ""},
		{`{"kind":"mobile","enabled":true}`, true, ""},
		{`{"kind":"mobile","enabled":false}`, true, ""},
		{`{"kind":"mobile","enabled":true}`, false, "mobile"},
		{`{"kind":"mobile","enabled":false}`, false, "mobile"},
		{`{"kind":"mobile","enabled":null}`, false, ""},
		{`{"kind":"mobile","enabled":1}`, false, ""},
		{`{"kind":"mobile","enabled":"true"}`, false, ""},
		{`{"kind":"mobile"}`, false, ""},
		{`{"kind":"connected","medium":"mobile","nearby":true}`, true, ""},
		{`{"kind":"disconnected"}`, true, ""},
		{`{"kind":"ready"}`, true, ""},
		{`{"kind":"notice","k\u0069nd":"ready"}`, true, ""},
		{`{"kind":"ready","kind":"clip"}`, true, "clip"},
		{`{"kind":"notice"}`, false, ""},
		{`{"kind":"image"}`, true, "image"},
		{`{"kind":"imageTest"}`, true, "imageTest"},
		{`{"kind":"image"}`, false, ""},
		{`{"kind":"imageTest"}`, false, ""},
		{`{"kind":"image","data":"` + string(bytes.Repeat([]byte{'a'}, maxLine)) + `"}`, true, ""},
		{`{"kind":"probe"}`, true, ""},
		{`{"kind":"probe"}`, false, "probe"},
		{`{"kind":"clip"}{"kind":"connected"}`, true, ""},
		{`{"kind":"clip","text":"🚀\n<hi>"}`, true, "clip"},
		{`{"kind":"clip","text":"` + string(bytes.Repeat([]byte{'a'}, maxLine)) + `"}`, false, ""},
	} {
		kind, data := frame([]byte(tc.in), tc.phone)
		if kind != tc.want {
			t.Errorf("want %q got %q", tc.want, kind)
		}
		if kind != "" && (bytes.Count(data, []byte(`"kind"`)) != 1 || data[len(data)-1] != '\n') {
			t.Error("invalid normalized frame")
		}
	}
}

// The Swift parent uses uppercase UUIDs. Android returns lowercase targets.
// Key order here matches the normalized wire format used in TestTransport.
const control = `{"action":"mediaPlay","at":1797624828812,"id":"C5900019-1DBF-40A3-B862-8BB288A1C1DC","kind":"control","target":"7c6c3f8e-1f64-48fc-b72e-9c5c5825a771"}`

func TestControlFrames(t *testing.T) {
	for _, action := range []string{"mediaPlay", "mediaPause", "mediaNext", "mediaPrevious", "ring", "stopRing", "answer", "decline", "hangup"} {
		packet := strings.Replace(control, "mediaPlay", action, 1)
		if kind, data := frame([]byte(packet), false); kind != "control" || string(data) != packet+"\n" {
			t.Errorf("parent action %s lost or altered", action)
		}
		if kind, data := frame([]byte(packet), true); kind != "" || data != nil {
			t.Errorf("phone originated action %s", action)
		}
	}
	for _, name := range []string{"media", "finder", "call", "controlResult"} {
		packet := []byte(fmt.Sprintf(`{"kind":%q}`, name))
		if kind, data := frame(packet, true); kind != name || !bytes.Equal(data, append(packet, '\n')) {
			t.Errorf("phone report %s lost or altered", name)
		}
		if kind, data := frame(packet, false); kind != "" || data != nil {
			t.Errorf("parent originated report %s", name)
		}
	}

	for _, test := range []struct{ from, to string }{
		{`"action":"mediaPlay",`, ``},
		{`"mediaPlay"`, `"MediaPlay"`},
		{`"mediaPlay"`, `"call"`},
		{`"mediaPlay"`, `"launch"`},
		{`"mediaPlay"`, `["ring"]`},
		{`"mediaPlay"`, `"ring","act\u0069on":"answer"`},
		{`"action"`, `"Action"`},
		{`"at"`, `"other":true,"at"`},
		{`"id"`, `"Id"`},
		{`"id"`, `"invalid"`},
		{`"target"`, `"session"`},
		{`C5900019-`, `C5900019`},
		{`7c6c3f8e-`, `zzzzzzzz-`},
		{`9c5c5825a771`, `9c5c5825a7710`},
		{`"7c6c3f8e-1f64-48fc-b72e-9c5c5825a771"`, `null`},
		{`"7c6c3f8e-1f64-48fc-b72e-9c5c5825a771"`, `""`},
		{`"at":1797624828812,`, ``},
		{`1797624828812`, `0`},
		{`1797624828812`, `-1`},
		{`1797624828812`, `"1797624828812"`},
		{`1797624828812`, `12.5`},
		{`1797624828812`, `null`},
		{`1797624828812`, `9223372036854775808`},
	} {
		packet := strings.Replace(control, test.from, test.to, 1)
		if kind, data := frame([]byte(packet), false); kind != "" || data != nil {
			t.Errorf("accepted invalid control field %s replaced with %s", test.from, test.to)
		}
	}
}

func TestTransport(t *testing.T) {
	mac, phone, other := testIdentity(t, 1), testIdentity(t, 2), testIdentity(t, 3)
	config, err := pinnedTLS(mac, phone.Certificate[0])
	if err != nil {
		t.Fatal(err)
	}
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	proxy, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer proxy.Close()
	direct, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer direct.Close()
	stdin, parent := io.Pipe()
	defer parent.Close()
	output, stdout := io.Pipe()
	defer output.Close()
	done := make(chan error, 1)
	// Exercise the real protocol on loopback without opening a LAN port.
	go func() {
		done <- serve(listener, proxy, direct, config, func(net.Conn) bool { return true }, stdin, stdout)
	}()
	// A full final 32 KiB chunk from an 8 MiB image. JSON encodes []byte
	// as standard base64, with padding and without line wraps.
	const imageID = "c5900019-1dbf-40a3-b862-8bb288a1c1dc"
	const imageSize = 8 << 20
	payload := bytes.Repeat([]byte{0xff, 0x00, 0x7c, 0xfd}, 8192)
	chunk := func(kind string) string {
		t.Helper()
		b, err := json.Marshal(map[string]any{
			"kind": kind, "id": imageID, "offset": imageSize - len(payload),
			"size": imageSize, "data": payload,
		})
		if err != nil {
			t.Fatal(err)
		}
		return string(b)
	}
	kinds := make(chan string, 16)
	video := sampleJPEG(64 << 10)
	go func() {
		s := bufio.NewScanner(output)
		s.Buffer(nil, maxLine+1)
		for s.Scan() {
			var m struct {
				Kind, Medium string
				Nearby       bool
				Replacement  bool
				ID           string
				Offset, Size int
				Seq          int
				Data         []byte
			}
			if err := json.Unmarshal(s.Bytes(), &m); err != nil {
				kinds <- "invalid"
				return
			}
			if m.Kind == "image" || m.Kind == "imageTest" {
				if m.ID != imageID || m.Size != imageSize || m.Offset != imageSize-len(payload) || !bytes.Equal(m.Data, payload) {
					kinds <- "corrupt image chunk"
					return
				}
			}
			if m.Kind == "webcamFrame" && (m.ID != id || m.Seq != 1 || !bytes.Equal(m.Data, video)) {
				kinds <- "corrupt webcam frame"
				return
			}
			if m.Kind == "dropChunk" {
				if m.ID != id || m.Offset != 0 || !bytes.Equal(m.Data, bytes.Repeat([]byte{0xff}, len(m.Data))) {
					kinds <- "corrupt drop chunk"
					return
				}
				kinds <- fmt.Sprintf("dropChunk %d", len(m.Data))
			} else if m.Kind == "connected" {
				state := fmt.Sprintf("connected %s %t", m.Medium, m.Nearby)
				if m.Replacement {
					state += " replacement"
				}
				kinds <- state
			} else {
				kinds <- m.Kind
			}
		}
	}()
	expect := func(want string) {
		t.Helper()
		select {
		case got := <-kinds:
			if got != want {
				t.Fatalf("want %s, got %s", want, got)
			}
		case <-time.After(2 * time.Second):
			t.Fatalf("missing %s", want)
		}
	}
	expect("ready")
	roots := x509.NewCertPool()
	roots.AddCert(mac.Leaf)
	dial := func(endpoint net.Listener, certs ...tls.Certificate) (*tls.Conn, error) {
		return tls.DialWithDialer(&net.Dialer{Timeout: 2 * time.Second}, "tcp", endpoint.Addr().String(), &tls.Config{RootCAs: roots, Certificates: certs, MinVersion: tls.VersionTLS13})
	}
	rejected := func(endpoint net.Listener, certs ...tls.Certificate) {
		t.Helper()
		// A TLS 1.3 client may learn of rejection on its first read.
		if bad, err := dial(endpoint, certs...); err == nil {
			bad.SetDeadline(time.Now().Add(time.Second))
			fmt.Fprintln(bad, `{"kind":"notice"}`)
			_, err := bad.Read(make([]byte, 256))
			bad.Close()
			if err == nil {
				t.Fatal("unexpected response to unauthorized client")
			}
			if timeout, ok := err.(net.Error); ok && timeout.Timeout() {
				t.Fatal("unpaired connection left open")
			}
		}
	}
	for _, endpoint := range []net.Listener{listener, proxy} {
		rejected(endpoint)
		rejected(endpoint, other)
	}
	line := func(c *tls.Conn, want string) {
		t.Helper()
		c.SetReadDeadline(time.Now().Add(2 * time.Second))
		var got []byte
		for {
			var b [1]byte
			if _, err := io.ReadFull(c, b[:]); err != nil {
				t.Fatalf("waiting for %s: %v", want, err)
			}
			if b[0] == '\n' {
				break
			}
			got = append(got, b[0])
		}
		if string(got) != want {
			t.Fatalf("want %s, got %s", want, got)
		}
	}
	const primary = `{"kind":"route","active":true}`
	const standby = `{"kind":"route","active":false}`
	const probe = `{"kind":"probe"}`
	client, err := tls.DialWithDialer(&net.Dialer{Timeout: 2 * time.Second}, "tcp", listener.Addr().String(),
		&tls.Config{RootCAs: roots, Certificates: []tls.Certificate{phone}, MinVersion: tls.VersionTLS13, NextProtos: []string{"galaxylink-idle/1"}})
	if err != nil {
		t.Fatal(err)
	}
	defer client.Close()
	if client.ConnectionState().NegotiatedProtocol != idleProtocol {
		t.Fatal("Updated client failed to negotiate idle protocol")
	}
	expect("connected wifi false")
	line(client, primary)
	client.SetDeadline(time.Now().Add(2 * time.Second))
	fmt.Fprintln(client, `{"kind":"connected"}`)
	fmt.Fprintln(client, `{"kind":"wifi","enabled":false}`)
	fmt.Fprintln(client, `{"kind":"route","active":false}`)
	fmt.Fprintln(client, `{"kind":"pong"}`)
	fmt.Fprintln(client, `{"kind":"notice"}`)
	expect("notice")
	fmt.Fprintln(parent, `{"kind":"probe"}`)
	if line, err := bufio.NewReader(client).ReadString('\n'); err != nil || line != "{\"kind\":\"probe\"}\n" {
		t.Fatalf("probe failed: %v", err)
	}
	next, err := dial(listener, phone)
	if err != nil {
		t.Fatal(err)
	}
	expect("connected wifi false replacement")
	line(next, primary)
	if _, err := client.Read(make([]byte, 256)); err != io.EOF {
		t.Fatalf("replaced connection did not close: %v", err)
	}
	fmt.Fprintln(next, `{"kind":"ack"}`)
	expect("ack")
	defer next.Close()
	ble, err := dial(proxy, phone)
	if err != nil {
		t.Fatal(err)
	}
	defer ble.Close()
	expect("connected wifi true")
	line(next, primary)
	line(ble, standby)
	fmt.Fprintln(ble, `{"kind":"notice"}`)
	fmt.Fprintln(ble, `{"kind":"wifi","enabled":false}`)
	fmt.Fprintln(parent, probe)
	line(next, probe)
	fmt.Fprintln(next, `{"kind":"ack"}`)
	expect("ack")
	// The test switch closes the current Wi-Fi session and rejects new ones.
	fmt.Fprintln(parent, `{"kind":"wifi","enabled":false}`)
	expect("connected bluetooth true")
	line(ble, primary)
	rejected(listener, phone)
	fmt.Fprintln(ble, `{"kind":"clip"}`)
	expect("clip")
	fmt.Fprintln(parent, `{"kind":"wifi","enabled":true}`)
	fmt.Fprintln(parent, probe)
	line(ble, probe)
	restored, err := dial(listener, phone)
	if err != nil {
		t.Fatal(err)
	}
	defer restored.Close()
	expect("connected wifi true")
	line(restored, primary)
	line(ble, standby)
	// Natural link failures must promote the surviving connection too.
	restored.Close()
	expect("connected bluetooth true")
	line(ble, primary)
	ble.Close()
	expect("disconnected")
	alone, err := dial(proxy, phone)
	if err != nil {
		t.Fatal(err)
	}
	defer alone.Close()
	expect("connected bluetooth true")
	line(alone, primary)
	wlan, err := dial(listener, phone)
	if err != nil {
		t.Fatal(err)
	}
	defer wlan.Close()
	expect("connected wifi true")
	line(wlan, primary)
	line(alone, standby)
	// A standby peer's chunk must never reach the parent. Its close event
	// follows the chunk on the same TLS stream and confirms it was processed.
	fmt.Fprintln(alone, chunk("image"))
	fmt.Fprintln(alone, dropTestChunk(32))
	fmt.Fprintln(alone, `{"kind":"handoff","id":"`+id+`","at":1,"url":"https://example.test/"}`)
	for _, name := range []string{"media", "finder", "call", "controlResult"} {
		fmt.Fprintf(alone, `{"kind":%q}`+"\n", name)
	}
	for _, kind := range []string{"imageTest", "image"} {
		fmt.Fprintln(wlan, chunk(kind))
		expect(kind)
		ack := fmt.Sprintf(`{"%s":"%s","kind":"ack"}`, kind, imageID)
		fmt.Fprintln(parent, ack)
		line(wlan, ack)
	}
	alone.Close()
	expect("connected wifi false")
	line(wlan, primary)
	wlan.Close()
	expect("disconnected")

	// Even the pinned phone cannot activate mobile by itself. The ack
	// ensures the previous command has reached the event loop before dialing.
	connect := func(endpoint net.Listener) *tls.Conn {
		t.Helper()
		c, err := dial(endpoint, phone)
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { c.Close() })
		return c
	}
	rejected(direct, phone)
	preferred := connect(listener)
	expect("connected wifi false")
	line(preferred, primary)
	fmt.Fprintln(preferred, `{"kind":"mobile","enabled":true}`)
	fmt.Fprintln(preferred, `{"kind":"ack"}`)
	expect("ack")
	rejected(direct, phone)
	fmt.Fprintln(parent, `{"kind":"mobile","enabled":true}`)
	fmt.Fprintln(parent, probe)
	line(preferred, probe)
	rejected(direct)
	rejected(direct, other)
	fallback := connect(direct)
	line(fallback, standby)
	line(preferred, primary)
	local := connect(proxy)
	expect("connected wifi true")
	line(preferred, primary)
	line(local, standby)
	line(fallback, standby)
	fmt.Fprintln(parent, probe)
	line(preferred, probe)

	// Commands go to the active peer only. Subsequent route announcements on
	// standby connections would instead read a command if one were leaked.
	issue := func(active *tls.Conn, action, report string) {
		t.Helper()
		packet := strings.Replace(control, "mediaPlay", action, 1)
		fmt.Fprintln(parent, packet)
		line(active, packet)
		fmt.Fprintln(active, packet) // never allow even the paired phone to issue commands
		fmt.Fprintf(active, `{"kind":%q}`+"\n", report)
		expect(report)
		fmt.Fprintln(active, `{"kind":"controlResult","ok":true,"id":"C5900019-1DBF-40A3-B862-8BB288A1C1DC"}`)
		expect("controlResult")
	}
	// Exercise actual authenticated routing with flat messages in both
	// directions and the largest Android-escaped chunk for each route.
	continuity := func(active *tls.Conn, size int) {
		t.Helper()
		data := dropTestChunk(size)
		if size == maxBLEChunk {
			fmt.Fprintln(parent, dropTestChunk(size+1))
			fmt.Fprintln(active, dropTestChunk(size+1))
		}
		fmt.Fprintln(parent, data)
		line(active, strings.ReplaceAll(data, `\/`, "/"))
		fmt.Fprintln(active, data)
		expect(fmt.Sprintf("dropChunk %d", size))
		// The wrong-way copies of both reply frames must be discarded.
		reply := `{"at":1,"id":"` + id + `","kind":"reply","text":"Test","token":"` + token + `"}`
		replyResult := `{"id":"` + id + `","kind":"replyResult","ok":true,"reason":"sent"}`
		fmt.Fprintln(parent, replyResult)
		fmt.Fprintln(parent, reply)
		line(active, reply)
		fmt.Fprintln(active, reply)
		fmt.Fprintln(active, replyResult)
		expect("replyResult")
		handoff := `{"at":1,"id":"` + id + `","kind":"handoff","url":"https://example.test/page"}`
		fmt.Fprintln(active, handoff)
		expect("handoff")
		fmt.Fprintln(parent, handoff)
		line(active, handoff)
	}
	// Send the same webcam messages on every authenticated route before
	// a valid hotspot request/result. On either fallback connection, the
	// first forwarded messages in *both* directions must be the hotspot pair.
	companion := func(active *tls.Conn, onWiFi bool) {
		t.Helper()
		start := `{"action":"start","at":1,"id":"` + id + `","kind":"webcam","seq":0}`
		request := `{"at":1,"id":"` + id + `","kind":"hotspot"}`
		fmt.Fprintln(parent, start)
		fmt.Fprintln(parent, request)
		if onWiFi {
			line(active, start)
		}
		line(active, request)
		fmt.Fprintln(active, `{"kind":"webcamState","id":"`+id+`","state":"live"}`)
		raw := packet(t, map[string]any{"kind": "webcamFrame", "id": id, "seq": 1, "data": video})
		fmt.Fprintln(active, strings.ReplaceAll(string(raw), "/", `\/`))
		fmt.Fprintln(active, `{"kind":"hotspotResult","id":"`+id+`","reason":"opened"}`)
		if onWiFi {
			expect("webcamState")
			expect("webcamFrame")
		}
		expect("hotspotResult")
	}
	issue(preferred, "mediaNext", "media")
	continuity(preferred, maxDropChunk)
	companion(preferred, true)

	// Disable Wi-Fi only. Bluetooth stays ahead of mobile, then its loss
	// promotes mobile with nearby=false. Verify both data directions.
	fmt.Fprintln(parent, `{"kind":"wifi","enabled":false}`)
	expect("connected bluetooth true")
	line(local, primary)
	line(fallback, standby)
	fmt.Fprintln(parent, probe)
	line(local, probe)
	issue(local, "ring", "finder")
	continuity(local, maxBLEChunk)
	companion(local, false)
	local.Close()
	expect("connected mobile false")
	line(fallback, primary)
	fmt.Fprintln(parent, probe)
	line(fallback, probe)
	issue(fallback, "decline", "call")
	continuity(fallback, maxDropChunk)
	companion(fallback, false)
	fmt.Fprintln(fallback, `{"kind":"mobile","enabled":false}`)
	fmt.Fprintln(fallback, `{"kind":"wifi","enabled":true}`)
	fmt.Fprintln(fallback, `{"kind":"notice"}`)
	expect("notice")
	rejected(listener, phone)

	fmt.Fprintln(parent, `{"kind":"mobile","enabled":false}`)
	expect("disconnected")
	rejected(direct, phone)
	again := connect(proxy)
	expect("connected bluetooth true")
	line(again, primary)
	fmt.Fprintln(parent, `{"kind":"mobile","enabled":true}`)
	fmt.Fprintln(parent, probe)
	line(again, probe)
	remote := connect(direct)
	line(again, primary)
	line(remote, standby)
	again.Close()
	expect("connected mobile false")
	line(remote, primary)
	fmt.Fprintln(parent, `{"kind":"wifi","enabled":true}`)
	fmt.Fprintln(parent, probe)
	line(remote, probe)
	recovered := connect(listener)
	expect("connected wifi false")
	line(recovered, primary)
	line(remote, standby)
	fmt.Fprintln(parent, `{"kind":"mobile","enabled":false}`)
	line(recovered, primary)
	fmt.Fprintln(parent, probe)
	line(recovered, probe)
	rejected(direct, phone)
	recovered.Close()
	expect("disconnected")
	parent.Close()
	select {
	case err := <-done:
		if err != nil {
			t.Fatal(err)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("transport did not exit on stdin EOF")
	}
}

func TestSameLAN(t *testing.T) {
	interfaces := []net.Addr{&net.IPNet{IP: net.ParseIP("192.168.0.2"), Mask: net.CIDRMask(24, 32)}}
	for _, tc := range []struct {
		local, remote string
		allowed       bool
	}{
		{"192.168.0.2", "192.168.0.3", true},
		{"192.168.0.2", "192.168.1.3", false},
		{"192.168.0.2", "203.0.113.2", false},
		{"192.168.0.2", "127.0.0.1", false},
		{"192.168.0.3", "192.168.0.4", false},
	} {
		if sameLAN(net.ParseIP(tc.local), net.ParseIP(tc.remote), interfaces) != tc.allowed {
			t.Errorf("unexpected LAN result for %s -> %s", tc.remote, tc.local)
		}
	}
}

func TestLocalHeartbeat(t *testing.T) {
	for _, tc := range []struct {
		protocol            string
		period              int
		wifiLimit, bleLimit time.Duration
	}{
		{"", 1, 16 * time.Second, 21 * time.Second},
		{"galaxylink-idle/1", 3, 30 * time.Second, 30 * time.Second},
	} {
		for tick := 1; tick <= 600; tick++ {
			if pingDue(tc.protocol, uint64(tick)) != (tick%tc.period == 0) {
				t.Fatalf("%s heartbeat missed its schedule at tick %d", tc.protocol, tick)
			}
		}
		for m, limit := range []time.Duration{tc.wifiLimit, tc.bleLimit, 60 * time.Second} {
			if pongTimeout(m, tc.protocol) != limit {
				t.Fatalf("deadline changed on medium %d", m)
			}
		}
	}
}
