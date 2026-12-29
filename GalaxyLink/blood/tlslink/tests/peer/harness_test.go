// Package peer drives the Blood transport from outside with Go's TLS client.
package peer

import (
	"bufio"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"encoding/pem"
	"fmt"
	"io"
	"math/big"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"testing"
	"time"
)

type running struct {
	mac, phone, other         tls.Certificate
	wifi, bluetooth, mobile   string
	wifiLoopback, dir, binary string
	in                        io.WriteCloser
	out                       io.ReadCloser
	cmd                       *exec.Cmd
}

// This Mac's own private address. Dialing it runs the real same-subnet check.
func lanAddress(t testing.TB) string {
	addrs, _ := net.InterfaceAddrs()
	for _, a := range addrs {
		if n, ok := a.(*net.IPNet); ok && n.IP.To4() != nil && n.IP.IsPrivate() {
			return n.IP.String()
		}
	}
	t.Skip("needs a private IPv4 address")
	return ""
}

func certFor(t testing.TB, key *ecdsa.PrivateKey, id int64) tls.Certificate {
	t.Helper()
	template := &x509.Certificate{
		SerialNumber: big.NewInt(id), NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour),
		KeyUsage: x509.KeyUsageDigitalSignature, IPAddresses: []net.IP{net.ParseIP("127.0.0.1"), net.ParseIP(lanAddress(t))},
	}
	der, err := x509.CreateCertificate(rand.Reader, template, template, &key.PublicKey, key)
	if err != nil {
		t.Fatal(err)
	}
	leaf, _ := x509.ParseCertificate(der)
	return tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key, Leaf: leaf}
}

func identity(t testing.TB, id int64) tls.Certificate {
	t.Helper()
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	return certFor(t, key, id)
}

func freePort(t testing.TB) string {
	l, err := net.Listen("tcp4", "0.0.0.0:0")
	if err != nil {
		t.Fatal(err)
	}
	defer l.Close()
	return fmt.Sprint(l.Addr().(*net.TCPAddr).Port)
}

func write(t testing.TB, path string, data []byte) {
	if err := os.WriteFile(path, data, 0600); err != nil {
		t.Fatal(err)
	}
}

func pairing(t testing.TB, mac tls.Certificate, pin []byte, keyType string) string {
	dir := t.TempDir()
	key := mac.PrivateKey.(*ecdsa.PrivateKey)
	der, _ := x509.MarshalPKCS8PrivateKey(key)
	if keyType == "EC PRIVATE KEY" {
		der, _ = x509.MarshalECPrivateKey(key)
	}
	write(t, filepath.Join(dir, "mac.pem"), pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: mac.Certificate[0]}))
	write(t, filepath.Join(dir, "mac.key"), pem.EncodeToMemory(&pem.Block{Type: keyType, Bytes: der}))
	write(t, filepath.Join(dir, "phone.der"), pin)
	return dir
}

func launch(t testing.TB, keyType string) *running {
	t.Helper()
	r := &running{mac: identity(t, 1), phone: identity(t, 2), other: identity(t, 3), binary: os.Getenv("HARNESS")}
	r.dir = pairing(t, r.mac, r.phone.Certificate[0], keyType)
	w, b, m := freePort(t), freePort(t), freePort(t)
	r.wifi, r.bluetooth, r.mobile = lanAddress(t)+":"+w, "127.0.0.1:"+b, "127.0.0.1:"+m
	r.wifiLoopback = "127.0.0.1:" + w
	r.cmd = exec.Command(r.binary, r.dir, w, b, m)
	r.cmd.Stderr = os.Stderr
	r.in, _ = r.cmd.StdinPipe()
	r.out, _ = r.cmd.StdoutPipe()
	if err := r.cmd.Start(); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { r.cmd.Process.Kill(); r.cmd.Wait() })
	return r
}

// events turns stdout into a channel, closed when the process ends.
func (r *running) events() chan string {
	ch := make(chan string, 256)
	go func() {
		s := bufio.NewScanner(r.out)
		s.Buffer(nil, 1<<20)
		for s.Scan() {
			ch <- s.Text()
		}
		close(ch)
	}()
	return ch
}

func next(t testing.TB, ch chan string, want string, limit time.Duration) {
	t.Helper()
	select {
	case got := <-ch:
		if got != want {
			t.Fatalf("want %s, got %s", want, got)
		}
	case <-time.After(limit):
		t.Fatalf("missing %s", want)
	}
}

func quiet(t testing.TB, ch chan string, d time.Duration) {
	t.Helper()
	select {
	case got := <-ch:
		t.Fatalf("unexpected %q", got)
	case <-time.After(d):
	}
}
