package phone

import (
	"bufio"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// shows waits until the pairing window shows something that starts with want.
func (m *mac) shows(want string) string {
	m.t.Helper()
	got := ""
	for end := time.Now().Add(10 * time.Second); time.Now().Before(end); time.Sleep(50 * time.Millisecond) {
		if got = m.seen("pairing"); strings.HasPrefix(got, want) {
			return got
		}
	}
	m.t.Fatalf("wanted %q, the window shows %q", want, got)
	return ""
}

// meet scans the code on the screen as the phone with this certificate, and clicks what the owner would.
func (m *mac) meet(phone tls.Certificate, name string, click string) string {
	m.t.Helper()
	b, err := hex.DecodeString(strings.TrimPrefix(m.shows("GALAXYLINK1:"), "GALAXYLINK1:"))
	check(m.t, err)
	key, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	discovery, _ := x509.MarshalPKIXPublicKey(&key.PublicKey)
	seal := func(use, extra string) []byte {
		h := hmac.New(sha256.New, b[32:48])
		c, d, n, e := sha256.Sum256(phone.Certificate[0]), sha256.Sum256(discovery), sha256.Sum256([]byte(name)), sha256.Sum256([]byte(extra))
		h.Write([]byte("Galaxy Link pairing v1 " + use + "\x00"))
		for _, part := range [][]byte{b[:32], c[:], d[:], n[:], e[:]} {
			h.Write(part)
		}
		return h.Sum(nil)
	}
	conn, err := tls.Dial("tcp4", fmt.Sprintf("%s:%d", net.IP(b[51:55]), binary.BigEndian.Uint16(b[48:50])), &tls.Config{
		Certificates: []tls.Certificate{phone}, MinVersion: tls.VersionTLS13, InsecureSkipVerify: true, NextProtos: []string{"galaxylink-pair/1"},
	})
	check(m.t, err)
	defer conn.Close()
	if h := sha256.Sum256(conn.ConnectionState().PeerCertificates[0].Raw); string(h[:]) != string(b[:32]) {
		m.t.Fatal("another certificate answered")
	}
	line, _ := json.Marshal(map[string]string{"kind": "pair", "discovery": hex.EncodeToString(discovery), "name": name, "proof": hex.EncodeToString(seal("phone", ""))})
	fmt.Fprintf(conn, "%s\n", line)
	n := binary.BigEndian.Uint64(append([]byte{0}, seal("code", "")[:7]...)) % 1000000
	if got, want := m.shows("ask "), fmt.Sprintf("ask %03d %03d|%s", n/1000, n%1000, name); got != want {
		m.t.Fatalf("the window shows %q, want %q", got, want)
	}
	m.do(click)
	r := bufio.NewReader(conn)
	r.ReadString('\n')
	answer, _ := r.ReadString('\n')
	return answer
}

// A Mac on its first day: it makes an identity, offers a code by itself, pairs, and connects.
func TestFirstLaunch(t *testing.T) {
	m := &mac{t: t, dir: filepath.Join(t.TempDir(), "Galaxy Link"), port: "57430"}
	check(t, os.Mkdir(m.dir, 0700))
	check(t, os.WriteFile(filepath.Join(m.dir, "helper"), []byte("#!/bin/sh\necho looking\ncat >/dev/null\n"), 0700))
	check(t, os.Mkdir(filepath.Join(m.dir, "downloads"), 0700))
	m.cmd = exec.Command(os.Getenv("SMOKE"))
	m.cmd.Env = append(os.Environ(), "GL_SMOKE_DIR="+m.dir, "GL_SMOKE_PORT="+m.port, "GL_SMOKE_COMMANDS=1")
	m.cmd.Stderr = os.Stderr
	check(t, m.cmd.Start())
	t.Cleanup(func() {
		m.cmd.Process.Kill()
		m.cmd.Wait()
		exec.Command("defaults", "delete", "local.galaxylink.smoke.prefs").Run()
	})
	m.phone, _ = identity(t, 2)
	// Saying no leaves nothing behind.
	if got := m.meet(m.phone, "Galaxy S25", "act 12"); !strings.Contains(got, "pairNo") {
		t.Fatalf("no answered %q", got)
	}
	m.shows("View.Expired")
	if _, err := os.Stat(filepath.Join(m.dir, "phone.der")); err == nil {
		t.Fatal("saved a refused phone")
	}
	m.do("act 10")
	if got := m.meet(m.phone, "Galaxy S25", "act 11"); !strings.Contains(got, `"paired"`) {
		t.Fatalf("yes answered %q", got)
	}
	m.shows("done Galaxy S25")
	// The ordinary, pinned link starts without a restart.
	m.connect()
	m.expect("probe")
	m.conn.Close()
	m.do("act 13")
	// Pairing another phone ends the first one's trust.
	m.do("act 10")
	next, _ := identity(t, 3)
	if got := m.meet(next, "Galaxy S26", "act 11"); !strings.Contains(got, `"paired"`) {
		t.Fatalf("second phone: %q", got)
	}
	first := m.phone
	m.phone = next
	m.connect()
	m.expect("probe")
	old, err := tls.Dial("tcp4", lan(t)+":"+m.port, &tls.Config{Certificates: []tls.Certificate{first}, MinVersion: tls.VersionTLS13, InsecureSkipVerify: true})
	if err == nil {
		old.SetDeadline(time.Now().Add(3 * time.Second))
		if n, err := old.Read(make([]byte, 1)); n != 0 || err == nil {
			t.Fatal("the replaced phone still connects")
		}
	}
}
