package peer

import (
	"bufio"
	"bytes"
	"crypto/ecdsa"
	"crypto/tls"
	"fmt"
	"io"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

const ready = `{"kind":"ready"}`
const wifiUp = `{"kind":"connected","medium":"wifi","nearby":false}`
const bleUp = `{"kind":"connected","medium":"bluetooth","nearby":true}`
const down = `{"kind":"disconnected"}`

func client(certs ...tls.Certificate) *tls.Config {
	return &tls.Config{InsecureSkipVerify: true, Certificates: certs, MinVersion: tls.VersionTLS12}
}

func dial(address string, c *tls.Config) (*tls.Conn, error) {
	return tls.DialWithDialer(&net.Dialer{Timeout: 3 * time.Second}, "tcp", address, c)
}

func mustDial(t testing.TB, address string, c *tls.Config) *tls.Conn {
	t.Helper()
	conn, err := dial(address, c)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { conn.Close() })
	return conn
}

// refused requires the server to close the connection without sending any application data.
func refused(t *testing.T, name, address string, c *tls.Config) {
	t.Helper()
	conn, err := dial(address, c)
	if err != nil {
		t.Logf("%s: handshake refused: %v", name, err)
		return
	}
	defer conn.Close()
	conn.SetDeadline(time.Now().Add(3 * time.Second))
	fmt.Fprintln(conn, `{"kind":"notice"}`)
	n, err := conn.Read(make([]byte, 256))
	if n > 0 || err == nil {
		t.Errorf("%s: received %d bytes", name, n)
	} else if e, ok := err.(net.Error); ok && e.Timeout() {
		t.Errorf("%s: connection left open", name)
	} else {
		t.Logf("%s: refused on first read: %v", name, err)
	}
}

func TestPolicy(t *testing.T) {
	r := launch(t, "EC PRIVATE KEY")
	ch := r.events()
	next(t, ch, ready, 5*time.Second)
	fmt.Fprintln(r.in, `{"kind":"mobile","enabled":true}`)
	time.Sleep(100 * time.Millisecond)

	key := r.phone.PrivateKey.(*ecdsa.PrivateKey)
	sameKey := certFor(t, key, 99)
	stolen := tls.Certificate{Certificate: r.phone.Certificate, PrivateKey: r.other.PrivateKey}
	appended := tls.Certificate{Certificate: [][]byte{r.other.Certificate[0], r.phone.Certificate[0]}, PrivateKey: r.other.PrivateKey}
	old := client(r.phone)
	old.MaxVersion = tls.VersionTLS12
	for name, address := range map[string]string{"wifi": r.wifi, "bluetooth": r.bluetooth, "mobile": r.mobile} {
		refused(t, name+" no certificate", address, client())
		refused(t, name+" wrong certificate", address, client(r.other))
		refused(t, name+" same key, different certificate", address, client(sameKey))
		refused(t, name+" pinned certificate, wrong key", address, client(stolen))
		refused(t, name+" pinned certificate second in the chain", address, client(appended))
		refused(t, name+" TLS 1.2", address, old)
	}
	quiet(t, ch, 200*time.Millisecond)

	// The certificate is right, but Wi-Fi peers must come from a private subnet.
	refused(t, "wifi listener over loopback", r.wifiLoopback, client(r.phone))
	quiet(t, ch, 200*time.Millisecond)

	// Neither a ticket nor a resumed session is ever offered.
	cache := &spyCache{}
	c := client(r.phone)
	c.ClientSessionCache = cache
	for i := 0; i < 2; i++ {
		conn := mustDial(t, r.wifi, c)
		next(t, ch, wifiUp, 3*time.Second)
		if _, err := bufio.NewReader(conn).ReadString('\n'); err != nil {
			t.Fatal(err)
		}
		if s := conn.ConnectionState(); s.DidResume || s.Version != tls.VersionTLS13 {
			t.Fatalf("resumed=%t version=%x", s.DidResume, s.Version)
		}
		conn.Close()
		next(t, ch, down, 3*time.Second)
	}
	if cache.stored > 0 {
		t.Errorf("server issued %d session tickets", cache.stored)
	}
}

type spyCache struct{ stored int }

func (s *spyCache) Get(string) (*tls.ClientSessionState, bool) { return nil, false }
func (s *spyCache) Put(_ string, c *tls.ClientSessionState) {
	if c != nil {
		s.stored++
	}
}

func TestLines(t *testing.T) {
	r := launch(t, "PRIVATE KEY")
	ch := r.events()
	next(t, ch, ready, 5*time.Second)
	conn := mustDial(t, r.wifi, client(r.phone))
	next(t, ch, wifiUp, 3*time.Second)
	// Split and coalesced writes, then the largest line allowed.
	for _, part := range []string{`{"kind"`, `:"notice"}` + "\n" + `{"kind":"ack"}` + "\n" + `{"ki`, `nd":"status"}` + "\n"} {
		io.WriteString(conn, part)
		time.Sleep(20 * time.Millisecond)
	}
	for _, kind := range []string{"notice", "ack", "status"} {
		next(t, ch, `{"kind":"`+kind+`"}`, 3*time.Second)
	}
	shell := `{"data":"","kind":"image"}`
	full := `{"data":"` + strings.Repeat("a", 128*1024-len(shell)) + `","kind":"image"}`
	fmt.Fprintln(conn, full)
	next(t, ch, full, 3*time.Second)
	// One byte more ends the session.
	go io.WriteString(conn, strings.Repeat("a", 128*1024+2))
	next(t, ch, down, 3*time.Second)
	conn.SetReadDeadline(time.Now().Add(3 * time.Second))
	if _, err := io.Copy(io.Discard, conn); err != nil && strings.Contains(err.Error(), "timeout") {
		t.Fatal("oversize sender left open")
	}
}

func closedAfter(t *testing.T, c net.Conn, low, high time.Duration) {
	t.Helper()
	start := time.Now()
	c.SetReadDeadline(start.Add(high + time.Second))
	_, err := io.Copy(io.Discard, c)
	took := time.Since(start)
	t.Logf("closed after %.1f s (%v)", took.Seconds(), err)
	if took < low || took > high {
		t.Errorf("want between %s and %s", low, high)
	}
}

func TestSlowHandshake(t *testing.T) {
	t.Parallel()
	r := launch(t, "PRIVATE KEY")
	ch := r.events()
	next(t, ch, ready, 5*time.Second)
	// Eight stalled handshakes fill the listener, a ninth is turned away at once.
	var stalled []net.Conn
	for i := 0; i < 8; i++ {
		c, err := net.Dial("tcp", r.wifi)
		if err != nil {
			t.Fatal(err)
		}
		defer c.Close()
		stalled = append(stalled, c)
	}
	ble, err := net.Dial("tcp", r.bluetooth)
	if err != nil {
		t.Fatal(err)
	}
	defer ble.Close()
	time.Sleep(100 * time.Millisecond)
	refused(t, "ninth connection", r.wifi, client(r.phone))
	closedAfter(t, stalled[0], 4*time.Second, 6*time.Second)
	mustDial(t, r.wifi, client(r.phone))
	next(t, ch, wifiUp, 3*time.Second)
	closedAfter(t, ble, 8*time.Second, 11*time.Second)
}

// Silence ends each session at its own limit, and pongs extend it. Pings keep their schedule.
// The system may run a timer up to a tenth late to save power.
func TestSilence(t *testing.T) {
	for _, tc := range []struct {
		name        string
		pong        bool
		pings, wait time.Duration
	}{{"wifi", false, 6, 16}, {"bluetooth", false, 6, 21}, {"mobile", false, 20, 60}, {"wifi", true, 6, 0}} {
		t.Run(fmt.Sprintf("%s-pong=%t", tc.name, tc.pong), func(t *testing.T) {
			t.Parallel()
			r := launch(t, "PRIVATE KEY")
			ch := r.events()
			next(t, ch, ready, 5*time.Second)
			address := map[string]string{"wifi": r.wifi, "bluetooth": r.bluetooth, "mobile": r.mobile}[tc.name]
			fmt.Fprintln(r.in, `{"kind":"mobile","enabled":true}`)
			time.Sleep(100 * time.Millisecond)
			conn := mustDial(t, address, client(r.phone))
			start := time.Now()
			limit := tc.wait * time.Second
			if tc.pong {
				limit = 27 * time.Second
			}
			conn.SetReadDeadline(start.Add(limit + 8*time.Second))
			in := bufio.NewReader(conn)
			pings := 0
			for {
				line, err := in.ReadString('\n')
				if err != nil {
					break
				}
				if strings.Contains(line, "ping") {
					pings++
					at := time.Since(start)
					want := time.Duration(pings) * tc.pings * time.Second
					if at < want-time.Second || at > want*11/10+time.Second {
						t.Errorf("ping %d at %s", pings, at)
					}
					if tc.pong {
						fmt.Fprintln(conn, `{"kind":"pong"}`)
						if at > 20*time.Second {
							return // alive well past the 16 s limit
						}
					}
				}
			}
			took := time.Since(start)
			t.Logf("silent session closed after %.1f s, %d pings", took.Seconds(), pings)
			if tc.pong || took < limit-time.Second || took > limit*11/10+time.Second {
				t.Errorf("closed after %s", took)
			}
		})
	}
}

// A peer that stops reading is dropped, and the app is refused rather than queued without bound.
func TestStalledPeer(t *testing.T) {
	t.Parallel()
	r := launch(t, "PRIVATE KEY")
	ch := r.events()
	next(t, ch, ready, 5*time.Second)
	mustDial(t, r.bluetooth, client(r.phone))
	next(t, ch, bleUp, 3*time.Second)
	raw, err := net.Dial("tcp", r.wifi)
	if err != nil {
		t.Fatal(err)
	}
	defer raw.Close()
	raw.(*net.TCPConn).SetReadBuffer(4096)
	if err := tls.Client(raw, client(r.phone)).Handshake(); err != nil {
		t.Fatal(err)
	}
	next(t, ch, `{"kind":"connected","medium":"wifi","nearby":true}`, 3*time.Second)
	start := time.Now()
	text := strings.Repeat("a", 120*1024)
	go func() {
		for i := 0; i < 200; i++ {
			fmt.Fprintf(r.in, "{\"kind\":\"clip\",\"text\":\"%s\"}\n", text)
		}
	}()
	next(t, ch, bleUp, 12*time.Second)
	t.Logf("stalled Wi-Fi peer dropped after %.1f s", time.Since(start).Seconds())
	if d := time.Since(start); d < 3500*time.Millisecond || d > 10*time.Second {
		t.Errorf("dropped after %s", d)
	}
}

// Unusable pairing files must stop the program, never weaken the check.
func TestPairingFiles(t *testing.T) {
	mac, phone, other := identity(t, 1), identity(t, 2), identity(t, 3)
	good := func() string { return pairing(t, mac, phone.Certificate[0], "PRIVATE KEY") }
	for name, spoil := range map[string]func(dir string){
		"missing pin":   func(d string) { os.Remove(filepath.Join(d, "phone.der")) },
		"empty pin":     func(d string) { write(t, filepath.Join(d, "phone.der"), nil) },
		"truncated pin": func(d string) { write(t, filepath.Join(d, "phone.der"), phone.Certificate[0][:100]) },
		"missing key":   func(d string) { os.Remove(filepath.Join(d, "mac.key")) },
		"garbage key":   func(d string) { write(t, filepath.Join(d, "mac.key"), bytes.Repeat([]byte("x"), 200)) },
		"key of another": func(d string) {
			b, _ := os.ReadFile(filepath.Join(pairing(t, other, phone.Certificate[0], "PRIVATE KEY"), "mac.key"))
			write(t, filepath.Join(d, "mac.key"), b)
		},
		"missing own cert":   func(d string) { os.Remove(filepath.Join(d, "mac.pem")) },
		"directory is empty": func(d string) { os.RemoveAll(d) },
	} {
		dir := good()
		spoil(dir)
		cmd := exec.Command(os.Getenv("HARNESS"), dir, freePort(t), freePort(t), freePort(t))
		in, _ := cmd.StdinPipe()
		out, _ := cmd.StdoutPipe()
		if err := cmd.Start(); err != nil {
			t.Fatal(err)
		}
		time.AfterFunc(3*time.Second, func() { in.Close() })
		text, _ := io.ReadAll(out)
		err := cmd.Wait()
		if err == nil || len(text) > 0 {
			t.Errorf("%s: err=%v output=%q", name, err, text)
		}
	}
}

// Stopping closes sessions silently, and the same ports work again at once, in this process or
// the next one.
func TestRestart(t *testing.T) {
	r := launch(t, "PRIVATE KEY")
	ch := r.events()
	next(t, ch, ready, 5*time.Second)
	for i := 0; i < 20; i++ {
		conn := mustDial(t, r.wifi, client(r.phone))
		next(t, ch, wifiUp, 3*time.Second)
		fmt.Fprintln(r.in, "restart")
		next(t, ch, ready, 5*time.Second)
		conn.SetReadDeadline(time.Now().Add(3 * time.Second))
		if _, err := io.Copy(io.Discard, conn); err != nil && strings.Contains(err.Error(), "timeout") {
			t.Fatal("session survived a stop")
		}
	}
	mustDial(t, r.wifi, client(r.phone))
	next(t, ch, wifiUp, 3*time.Second)
	r.cmd.Process.Kill()
	r.cmd.Wait()
	again := exec.Command(r.cmd.Path, r.cmd.Args[1:]...)
	r.in, _ = again.StdinPipe()
	r.out, _ = again.StdoutPipe()
	if err := again.Start(); err != nil {
		t.Fatal(err)
	}
	defer func() { again.Process.Kill(); again.Wait() }()
	next(t, r.events(), ready, 5*time.Second)
}

// A busy mobile port leaves the local routes working. A busy local port is a failure.
func TestBusyPorts(t *testing.T) {
	for i, name := range []string{"wifi", "bluetooth", "mobile"} {
		r := launch(t, "PRIVATE KEY")
		ch := r.events()
		next(t, ch, ready, 5*time.Second)
		args := append([]string{}, r.cmd.Args[1:]...)
		for j := 1; j < 4; j++ {
			if j != i+1 {
				args[j] = freePort(t)
			}
		}
		second := exec.Command(r.cmd.Path, args...)
		in, _ := second.StdinPipe()
		out, _ := second.StdoutPipe()
		if err := second.Start(); err != nil {
			t.Fatal(err)
		}
		time.AfterFunc(5*time.Second, func() { in.Close() })
		text, _ := io.ReadAll(out)
		err := second.Wait()
		t.Logf("busy %s: output %q, %v", name, text, err)
		if name == "mobile" && (err != nil || string(text) != ready+"\n") || name != "mobile" && (err == nil || strings.Contains(string(text), "ready")) {
			t.Error("wrong outcome")
		}
	}
}

// While one local port is still being retried, a phone on another must not get a session the app
// has not heard of.
func TestEarlyPhone(t *testing.T) {
	r := launch(t, "PRIVATE KEY")
	next(t, r.events(), ready, 5*time.Second)
	args := append([]string{}, r.cmd.Args[1:]...)
	wifi, held := freePort(t), freePort(t)
	args[1], args[2], args[3] = wifi, held, freePort(t)
	block, err := net.Listen("tcp4", "127.0.0.1:"+held)
	if err != nil {
		t.Fatal(err)
	}
	second := exec.Command(r.cmd.Path, args...)
	in, _ := second.StdinPipe()
	defer in.Close()
	out, _ := second.StdoutPipe()
	if err := second.Start(); err != nil {
		t.Fatal(err)
	}
	time.AfterFunc(900*time.Millisecond, func() { block.Close() })
	lines := make(chan string, 16)
	go func() {
		for s := bufio.NewScanner(out); s.Scan(); {
			lines <- s.Text()
		}
	}()
	host, _, _ := net.SplitHostPort(r.wifi)
	early := false
	for end := time.Now().Add(6 * time.Second); time.Now().Before(end); time.Sleep(50 * time.Millisecond) {
		c, err := dial(net.JoinHostPort(host, wifi), client(r.phone))
		if err != nil {
			continue
		}
		c.SetDeadline(time.Now().Add(2 * time.Second))
		if _, err := c.Read(make([]byte, 1)); err != nil {
			c.Close()
			continue
		}
		defer c.Close()
		select {
		case first := <-lines:
			if first != ready {
				t.Fatalf("a session before ready: %q", first)
			}
		default:
			early = true
		}
		if early {
			t.Fatal("the phone got a session before the app was ready")
		}
		if up := <-lines; !strings.Contains(up, `"connected"`) {
			t.Fatalf("got %q", up)
		}
		return
	}
	t.Fatal("never connected")
}
