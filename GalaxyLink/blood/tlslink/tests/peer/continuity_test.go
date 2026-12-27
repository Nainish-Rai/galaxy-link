package peer

import (
	"bufio"
	"bytes"
	"crypto/tls"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"fmt"
	"image"
	"image/jpeg"
	"strings"
	"testing"
	"time"
)

const (
	id           = "114a69c9-4181-42be-981c-f359c1cbe73b"
	token        = "00000000-0000-4000-8000-000000000002"
	maxDropChunk = 32 << 10
	maxBLEChunk  = 4 << 10
	idleProtocol = "galaxylink-idle/1"
)

func dropTestChunk(size int) string {
	// Android can escape every slash, including all slashes from these bytes.
	encoded := base64.StdEncoding.EncodeToString(bytes.Repeat([]byte{0xff}, size))
	return fmt.Sprintf(`{"data":"%s","id":"%s","kind":"dropChunk","offset":0}`, strings.ReplaceAll(encoded, "/", `\/`), id)
}

// Pad a real one-pixel JPEG using a comment marker to check both sides of
// the decoded byte limits. No camera, photo library or image files involved.
func sampleJPEG(size int) []byte {
	var b bytes.Buffer
	if err := jpeg.Encode(&b, image.NewGray(image.Rect(0, 0, 1, 1)), nil); err != nil {
		panic(err)
	}
	if size == 0 {
		return b.Bytes()
	}
	comment := make([]byte, size-b.Len())
	comment[0], comment[1] = 0xff, 0xfe
	binary.BigEndian.PutUint16(comment[2:], uint16(len(comment)-2))
	return bytes.Join([][]byte{b.Bytes()[:2], comment, b.Bytes()[2:]}, nil)
}

func packet(t *testing.T, fields map[string]any) []byte {
	t.Helper()
	wire, err := json.Marshal(fields)
	if err != nil {
		t.Fatal(err)
	}
	return wire
}

func idle(c *tls.Config) *tls.Config {
	c.NextProtos = []string{idleProtocol}
	return c
}

// A phone that knows the idle protocol negotiates it. An older one still connects without it.
func TestProtocol(t *testing.T) {
	r := launch(t, "PRIVATE KEY")
	next(t, r.events(), ready, 5*time.Second)
	for _, tc := range []struct {
		offer []string
		want  string
	}{{nil, ""}, {[]string{idleProtocol}, idleProtocol}, {[]string{"other", idleProtocol}, idleProtocol}} {
		c := client(r.phone)
		c.NextProtos = tc.offer
		conn := mustDial(t, r.wifi, c)
		conn.SetDeadline(time.Now().Add(3 * time.Second))
		if got, err := bufio.NewReader(conn).ReadString('\n'); err != nil || got != `{"kind":"route","active":true}`+"\n" {
			t.Fatalf("offering %v: %q %v", tc.offer, got, err)
		}
		if got := conn.ConnectionState().NegotiatedProtocol; got != tc.want {
			t.Errorf("offering %v negotiated %q", tc.offer, got)
		}
	}
	// As with Go's server, a client that insists on something else is turned away.
	c := client(r.phone)
	c.NextProtos = []string{"other"}
	refused(t, "unknown protocol", r.wifi, c)
}

// pings reports when pings arrive, answering each one while answer is true.
func pings(t *testing.T, conn *tls.Conn, answer bool) chan time.Time {
	ch := make(chan time.Time, 64)
	go func() {
		defer close(ch)
		in := bufio.NewReader(conn)
		for {
			s, err := in.ReadString('\n')
			if err != nil {
				return
			}
			if s == `{"kind":"ping"}`+"\n" {
				ch <- time.Now()
				if answer {
					fmt.Fprintln(conn, `{"kind":"pong"}`)
				}
			}
		}
	}()
	return ch
}

func within(t *testing.T, what string, got, low, high time.Duration) {
	t.Helper()
	if got < low || got > high {
		t.Errorf("%s after %v, want %v to %v", what, got, low, high)
	} else {
		t.Logf("%s after %v", what, got.Round(10*time.Millisecond))
	}
}

// Idle phones are pinged every 18 s on both local routes at once. A legacy session that opens
// during a wait gets its own 6 s cadence without delaying them.
func TestHeartbeat(t *testing.T) {
	if testing.Short() {
		t.Skip("slow")
	}
	t.Parallel()
	r := launch(t, "PRIVATE KEY")
	next(t, r.events(), ready, 5*time.Second)
	start := time.Now()
	ble := pings(t, mustDial(t, r.bluetooth, idle(client(r.phone))), true)
	time.Sleep(2 * time.Second)
	wifi := pings(t, mustDial(t, r.wifi, idle(client(r.phone))), true)
	a, b := <-ble, <-wifi
	within(t, "first idle ping", a.Sub(start), 17500*time.Millisecond, 21*time.Second)
	if d := a.Sub(b).Abs(); d > 200*time.Millisecond {
		t.Errorf("the two routes were pinged %v apart", d)
	}
	old := time.Now()
	legacy := pings(t, mustDial(t, r.wifi, client(r.phone)), true)
	x := <-legacy
	y := <-legacy
	within(t, "first legacy ping", x.Sub(old), 0, 7*time.Second)
	within(t, "second legacy ping", y.Sub(x), 5*time.Second, 7*time.Second)
	within(t, "second idle ping", (<-ble).Sub(a), 17*time.Second, 21*time.Second)
}

// Without pongs an idle session lasts 30 s.
func TestIdleSilence(t *testing.T) {
	if testing.Short() {
		t.Skip("slow")
	}
	t.Parallel()
	r := launch(t, "PRIVATE KEY")
	next(t, r.events(), ready, 5*time.Second)
	start := time.Now()
	for range pings(t, mustDial(t, r.wifi, idle(client(r.phone))), false) {
	}
	within(t, "silent idle session closed", time.Since(start), 29*time.Second, 34*time.Second)
}
