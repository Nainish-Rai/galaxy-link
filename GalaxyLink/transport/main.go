// Galaxy Link's private Wi-Fi, Bluetooth and direct P2P transport. Only the parent process and one
// authenticated phone exchange messages. No message content goes to disk.
package main

import (
	"bufio"
	"bytes"
	"crypto/tls"
	"crypto/x509"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"path/filepath"
	"regexp"
	"sync/atomic"
	"time"
	"unicode/utf8"
)

const (
	maxLine          = 128 * 1024
	pingPeriod       = 6 * time.Second
	idleProtocol     = "galaxylink-idle/1"
	idleTicks        = 3
	mobilePingPeriod = 20 * time.Second
)

// Ordered by preference, highest first.
const (
	wifi = iota
	bluetooth
	mobile
	mediumCount
)

func main() {
	if len(os.Args) != 2 {
		fmt.Fprintln(os.Stderr, "Galaxy Link needs its pairing directory")
		os.Exit(2)
	}
	identity, err := tls.LoadX509KeyPair(filepath.Join(os.Args[1], "mac.pem"), filepath.Join(os.Args[1], "mac.key"))
	pin, readErr := os.ReadFile(filepath.Join(os.Args[1], "phone.der"))
	if err != nil || readErr != nil {
		fmt.Fprintln(os.Stderr, "Cannot read Galaxy Link pairing files")
		os.Exit(1)
	}
	config, err := pinnedTLS(identity, pin)
	if err != nil {
		fmt.Fprintln(os.Stderr, "Invalid phone certificate")
		os.Exit(1)
	}
	listener, err := net.Listen("tcp4", ":49387")
	if err != nil {
		fmt.Fprintln(os.Stderr, "Cannot listen on port 49387")
		os.Exit(1)
	}
	proxy, err := net.Listen("tcp4", "127.0.0.1:49388")
	if err != nil {
		listener.Close()
		fmt.Fprintln(os.Stderr, "Cannot listen for Bluetooth proxy")
		os.Exit(1)
	}
	direct, err := net.Listen("tcp4", "127.0.0.1:49389")
	if err != nil {
		// A busy optional proxy port must not break the local links.
		fmt.Fprintln(os.Stderr, "Direct P2P proxy unavailable")
	}
	if err := serve(listener, proxy, direct, config, localPeer, os.Stdin, os.Stdout); err != nil {
		fmt.Fprintln(os.Stderr, "Galaxy Link transport stopped unexpectedly")
		os.Exit(1)
	}
}

// TLS verifies possession of the key during the handshake. Trust only the
// exact certificate provisioned over USB, never a CA or a cached session.
func pinnedTLS(identity tls.Certificate, pin []byte) (*tls.Config, error) {
	if _, err := x509.ParseCertificate(pin); err != nil {
		return nil, err
	}
	return &tls.Config{
		Certificates:           []tls.Certificate{identity},
		MinVersion:             tls.VersionTLS13,
		NextProtos:             []string{idleProtocol},
		ClientAuth:             tls.RequireAnyClientCert,
		SessionTicketsDisabled: true,
		VerifyConnection: func(s tls.ConnectionState) error {
			if len(s.PeerCertificates) == 0 || !bytes.Equal(s.PeerCertificates[0].Raw, pin) {
				return errors.New("unpaired phone")
			}
			return nil
		},
	}, nil
}

// Re-evaluate addresses on each connection to survive network changes.
func localPeer(c net.Conn) bool {
	local := c.LocalAddr().(*net.TCPAddr).IP
	remote := c.RemoteAddr().(*net.TCPAddr).IP
	addrs, err := net.InterfaceAddrs()
	return err == nil && sameLAN(local, remote, addrs)
}

func sameLAN(local, remote net.IP, addrs []net.Addr) bool {
	if !local.IsPrivate() || !remote.IsPrivate() {
		return false
	}
	for _, addr := range addrs {
		if subnet, ok := addr.(*net.IPNet); ok && local.Equal(subnet.IP) && subnet.Contains(remote) {
			return true
		}
	}
	return false
}

var controlID = regexp.MustCompile(`(?i)^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`)

// Normalize the JSON before forwarding so duplicate or escaped keys cannot
// make a downstream parser interpret a different message kind.
func frame(line []byte, fromPhone bool) (kind string, data []byte) {
	if len(line) > maxLine || !utf8.Valid(line) {
		return "", nil
	}
	var raw map[string]json.RawMessage
	if json.Unmarshal(line, &raw) != nil || json.Unmarshal(raw["kind"], &kind) != nil {
		return "", nil
	}
	var normalized any = raw
	switch kind {
	case "clip", "ack":
	case "wifi", "mobile":
		v := string(raw["enabled"])
		if fromPhone || (v != "true" && v != "false") {
			return "", nil
		}
	case "probe":
		if fromPhone || !strictFields(line).validProbe() {
			return "", nil
		}
	case "status":
		if !fromPhone || !strictFields(line).validStatus() {
			return "", nil
		}
	case "notice":
		extended := raw["replyToken"] != nil || raw["dismissToken"] != nil || raw["family"] != nil
		if !fromPhone || (extended && !strictFields(line).validNotice()) {
			return "", nil
		}
	case "control":
		if fromPhone || !strictFields(line).validControl() {
			return "", nil
		}
	case "remove", "test", "pong", "image", "imageTest", "media", "finder", "call", "controlResult":
		if !fromPhone {
			return "", nil
		}
	default:
		m := strictFields(line)
		if !m.validContinuity(fromPhone) {
			return "", nil
		}
		normalized = m
	}
	var b bytes.Buffer
	encoder := json.NewEncoder(&b)
	encoder.SetEscapeHTML(false)
	if encoder.Encode(normalized) != nil || b.Len() > maxLine+1 {
		return "", nil
	}
	return kind, b.Bytes()
}

type event struct {
	peer   *tls.Conn // nil for the parent
	medium int
	kind   string
	data   []byte
}

// One authenticated session per medium. Only the active one carries content.
type routes [mediumCount]*tls.Conn

func (r routes) selected() int {
	for m, c := range r {
		if c != nil {
			return m
		}
	}
	return -1
}

func (r routes) active() *tls.Conn {
	if m := r.selected(); m >= 0 {
		return r[m]
	}
	return nil
}

func (r *routes) drop(m int) {
	if c := r[m]; c != nil {
		c.Close()
		r[m] = nil
	}
}

func (r *routes) send(m int, data []byte) {
	if c := r[m]; c != nil {
		c.SetWriteDeadline(time.Now().Add(4 * time.Second))
		if _, err := c.Write(data); err != nil {
			r.drop(m)
		}
	}
}

// Send roles before telling Swift to probe the new route. A failing write
// may itself change the selected route, so reconcile until stable.
func (r *routes) reconcile(before routes, out io.Writer) error {
	for snapshot := *r; ; snapshot = *r {
		for m, c := range snapshot {
			if c != nil {
				r.send(m, []byte(fmt.Sprintf("{\"kind\":\"route\",\"active\":%t}\n", c == snapshot.active())))
			}
		}
		if snapshot == *r {
			break
		}
	}
	nearby := r[bluetooth] != nil
	if before.active() == r.active() && (before[bluetooth] != nil) == nearby {
		return nil
	}
	if r.active() == nil {
		_, err := fmt.Fprintln(out, `{"kind":"disconnected"}`)
		return err
	}
	medium := [mediumCount]string{"wifi", "bluetooth", "mobile"}[r.selected()]
	var replacement string
	if before.selected() == r.selected() && before.active() != r.active() {
		// A new TLS connection invalidates pending transfers and replies even if
		// the medium did not change. Standby-only changes leave them intact.
		replacement = `,"replacement":true`
	}
	_, err := fmt.Fprintf(out, `{"kind":"connected","medium":"%s","nearby":%t%s}`+"\n", medium, nearby, replacement)
	return err
}

// A single event loop owns all writes and route decisions. Late reads from
// a replaced session are ignored, including its disconnect event.
func serve(listener, proxy, direct net.Listener, config *tls.Config, permit func(net.Conn) bool, in io.Reader, out io.Writer) error {
	defer listener.Close()
	defer proxy.Close()
	done := make(chan struct{})
	defer close(done)
	events := make(chan event)
	emit := func(e event) bool {
		select {
		case events <- e:
			return true
		case <-done:
			return false
		}
	}
	go func() {
		readFrames(in, nil, -1, emit)
		emit(event{kind: "eof"})
	}()
	var disabled [mediumCount]atomic.Bool
	disabled[mobile].Store(true)
	go acceptPeers(listener, wifi, config, func(c net.Conn) bool {
		return !disabled[wifi].Load() && permit(c)
	}, emit)
	go acceptPeers(proxy, bluetooth, config, func(c net.Conn) bool {
		return c.RemoteAddr().(*net.TCPAddr).IP.IsLoopback()
	}, emit)

	if direct != nil {
		defer direct.Close()
		go acceptPeers(direct, mobile, config, func(c net.Conn) bool {
			return !disabled[mobile].Load() && c.RemoteAddr().(*net.TCPAddr).IP.IsLoopback()
		}, emit)
	}

	tick := time.NewTicker(pingPeriod)
	defer tick.Stop()
	mobileTick := time.NewTicker(mobilePingPeriod)
	defer mobileTick.Stop()
	ping := []byte("{\"kind\":\"ping\"}\n")
	var peers routes
	var ticks uint64
	defer peers.drop(wifi)
	defer peers.drop(bluetooth)
	defer peers.drop(mobile)
	if _, err := fmt.Fprintln(out, `{"kind":"ready"}`); err != nil {
		return err
	}
	for {
		before := peers
		select {
		case <-tick.C:
			// Align the two local heartbeats so an idle phone can sleep
			// between them. Legacy peers retain their six-second cadence.
			ticks++
			for _, m := range []int{wifi, bluetooth} {
				if c := peers[m]; c != nil && pingDue(c.ConnectionState().NegotiatedProtocol, ticks) {
					peers.send(m, ping)
				}
			}
		case <-mobileTick.C:
			peers.send(mobile, ping)
		case e := <-events:
			switch e.kind {
			case "eof":
				return nil
			case "failed":
				return errors.New("accept failed")
			case "wifi", "mobile":
				var cmd struct{ Enabled bool }
				if json.Unmarshal(e.data, &cmd) != nil {
					continue
				}
				m := wifi
				if e.kind == "mobile" {
					m = mobile
				}
				disabled[m].Store(!cmd.Enabled)
				if !cmd.Enabled {
					peers.drop(m)
				}
			case "open":
				if disabled[e.medium].Load() {
					e.peer.Close()
					continue
				}
				peers.drop(e.medium)
				peers[e.medium] = e.peer
			case "close":
				if peers[e.medium] == e.peer {
					peers.drop(e.medium)
				}
			default:
				// A handover can occur after a frame was queued. Check the
				// active transport here so even a late webcam control or JPEG
				// can never spill onto mobile data or Bluetooth.
				if webcamMessage(e.kind) && peers.selected() != wifi {
					continue
				}
				if e.kind == "dropChunk" && peers.selected() == bluetooth {
					// The selected route is only known here, after the event
					// enters the single writer. Enforce the BLE budget both ways.
					var chunk struct{ Data []byte }
					if json.Unmarshal(e.data, &chunk) != nil || len(chunk.Data) > maxBLEChunk {
						continue
					}
				}
				if e.peer != nil {
					if peers.active() == e.peer {
						if _, err := out.Write(e.data); err != nil {
							return err
						}
					}
				} else if m := peers.selected(); m >= 0 {
					peers.send(m, e.data)
				}
			}
		}
		if before != peers {
			if err := peers.reconcile(before, out); err != nil {
				return err
			}
		}
	}
}

func acceptPeers(l net.Listener, medium int, config *tls.Config, permit func(net.Conn) bool, emit func(event) bool) {
	slots := make(chan struct{}, 8)
	for {
		c, err := l.Accept()
		if err != nil {
			emit(event{kind: "failed"})
			return
		}
		if !permit(c) {
			c.Close()
			continue
		}
		select {
		case slots <- struct{}{}:
		default:
			c.Close()
			continue
		}
		go func() {
			defer func() { <-slots }()
			defer c.Close()
			conn := tls.Server(c, config)
			timeout := 5 * time.Second
			if medium == bluetooth || medium == mobile {
				timeout = 15 * time.Second
			}
			conn.SetDeadline(time.Now().Add(timeout))
			if conn.Handshake() != nil {
				return
			}
			conn.SetDeadline(time.Time{})
			if !emit(event{peer: conn, medium: medium, kind: "open"}) {
				return
			}
			readFrames(conn, conn, medium, emit)
			emit(event{peer: conn, medium: medium, kind: "close"})
		}()
	}
}

func pingDue(protocol string, ticks uint64) bool {
	return protocol != idleProtocol || ticks%idleTicks == 0
}

func pongTimeout(medium int, protocol string) time.Duration {
	switch {
	case medium == mobile:
		return 60 * time.Second
	case protocol == idleProtocol:
		return idleTicks*pingPeriod + 12*time.Second
	case medium == bluetooth:
		return 21 * time.Second
	default:
		return 16 * time.Second
	}
}

func readFrames(r io.Reader, peer *tls.Conn, medium int, emit func(event) bool) {
	var pongLimit time.Duration
	if peer != nil {
		pongLimit = pongTimeout(medium, peer.ConnectionState().NegotiatedProtocol)
		peer.SetReadDeadline(time.Now().Add(pongLimit))
	}
	buf := bufio.NewReaderSize(r, maxLine+1)
	for {
		line, err := buf.ReadSlice('\n')
		if err != nil {
			return
		}
		kind, data := frame(line[:len(line)-1], peer != nil)
		if data == nil {
			continue
		}
		if kind == "pong" {
			peer.SetReadDeadline(time.Now().Add(pongLimit))
			continue
		}
		if !emit(event{peer, medium, kind, data}) {
			return
		}
	}
}
