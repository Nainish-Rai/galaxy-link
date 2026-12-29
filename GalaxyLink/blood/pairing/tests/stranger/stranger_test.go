// Package stranger pairs with a Mac showing a code, as its owner's phone and as everyone else.
// The proofs are made here from the written protocol, not from the Blood code they check.
package stranger

import (
	"bufio"
	"bytes"
	"crypto/ecdsa"
	"crypto/ed25519"
	"crypto/elliptic"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"io"
	"math/big"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

const protocol = "galaxylink-pair/1"

type mac struct {
	dir string
	in  io.WriteCloser
	say chan string
}

type offer struct {
	mac, secret []byte
	address     string
}

type phone struct {
	cert      tls.Certificate
	discovery []byte
	name      string
}

func open(t *testing.T, dir string, life int) *mac {
	t.Helper()
	l, err := net.Listen("tcp4", "0.0.0.0:0")
	if err != nil {
		t.Fatal(err)
	}
	port := l.Addr().(*net.TCPAddr).Port
	l.Close()
	cmd := exec.Command(os.Getenv("MEET"), dir, fmt.Sprint(port), fmt.Sprint(life))
	cmd.Stderr = os.Stderr
	m := &mac{dir: dir, say: make(chan string, 64)}
	m.in, _ = cmd.StdinPipe()
	out, _ := cmd.StdoutPipe()
	if err := cmd.Start(); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { cmd.Process.Kill(); cmd.Wait() })
	go func() {
		s := bufio.NewScanner(out)
		for s.Scan() {
			m.say <- s.Text()
		}
		close(m.say)
	}()
	return m
}

func (m *mac) next(t *testing.T, prefix string) string {
	t.Helper()
	select {
	case got := <-m.say:
		if !strings.HasPrefix(got, prefix) {
			t.Fatalf("want %q, got %q", prefix, got)
		}
		return strings.TrimPrefix(got, prefix)
	case <-time.After(8 * time.Second):
		t.Fatalf("missing %q", prefix)
		return ""
	}
}

func (m *mac) quiet(t *testing.T) {
	t.Helper()
	select {
	case got := <-m.say:
		t.Fatalf("unexpected %q", got)
	case <-time.After(300 * time.Millisecond):
	}
}

func (m *mac) code(t *testing.T) offer {
	t.Helper()
	fmt.Fprintln(m.in, "begin")
	m.next(t, "starting")
	text := m.next(t, "code ")
	b, err := hex.DecodeString(strings.TrimPrefix(text, "GALAXYLINK1:"))
	if err != nil || len(b) < 55 {
		t.Fatalf("code %q: %v", text, err)
	}
	return offer{b[:32], b[32:48], fmt.Sprintf("%s:%d", net.IP(b[51:55]), binary.BigEndian.Uint16(b[48:50]))}
}

func (m *mac) paired() bool {
	_, a := os.Stat(filepath.Join(m.dir, "phone.der"))
	_, b := os.Stat(filepath.Join(m.dir, "discovery.der"))
	return a == nil || b == nil
}

func selfSigned(t *testing.T, public, private any) tls.Certificate {
	t.Helper()
	n, _ := rand.Int(rand.Reader, big.NewInt(1<<62))
	c := &x509.Certificate{SerialNumber: n, Subject: pkix.Name{CommonName: "phone"}, NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour)}
	der, err := x509.CreateCertificate(rand.Reader, c, c, public, private)
	if err != nil {
		t.Fatal(err)
	}
	return tls.Certificate{Certificate: [][]byte{der}, PrivateKey: private}
}

func newPhone(t *testing.T, name string) phone {
	t.Helper()
	key, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	other, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	spki, _ := x509.MarshalPKIXPublicKey(&other.PublicKey)
	return phone{selfSigned(t, &key.PublicKey, key), spki, name}
}

func seal(o offer, p phone, use, extra string) []byte {
	h := hmac.New(sha256.New, o.secret)
	cert, disc, name, more := sha256.Sum256(p.cert.Certificate[0]), sha256.Sum256(p.discovery), sha256.Sum256([]byte(p.name)), sha256.Sum256([]byte(extra))
	h.Write([]byte("Galaxy Link pairing v1 " + use + "\x00"))
	for _, b := range [][]byte{o.mac, cert[:], disc[:], name[:], more[:]} {
		h.Write(b)
	}
	return h.Sum(nil)
}

func claim(o offer, p phone) string {
	b, _ := json.Marshal(map[string]string{"kind": "pair", "discovery": hex.EncodeToString(p.discovery), "name": p.name, "proof": hex.EncodeToString(seal(o, p, "phone", ""))})
	return string(b) + "\n"
}

func digits(o offer, p phone) string {
	s := seal(o, p, "code", "")
	n := binary.BigEndian.Uint64(append([]byte{0}, s[:7]...)) % 1000000
	return fmt.Sprintf("%03d %03d", n/1000, n%1000)
}

func dial(o offer, p phone, change func(*tls.Config)) (*tls.Conn, error) {
	c := &tls.Config{
		MinVersion: tls.VersionTLS13, InsecureSkipVerify: true, NextProtos: []string{protocol}, Certificates: []tls.Certificate{p.cert},
		VerifyPeerCertificate: func(raw [][]byte, _ [][]*x509.Certificate) error {
			if h := sha256.Sum256(raw[0]); len(raw) != 1 || !bytes.Equal(h[:], o.mac) {
				return fmt.Errorf("not the Mac in the code")
			}
			return nil
		},
	}
	if change != nil {
		change(c)
	}
	conn, err := tls.DialWithDialer(&net.Dialer{Timeout: 3 * time.Second}, "tcp4", o.address, c)
	if conn != nil {
		conn.SetDeadline(time.Now().Add(6 * time.Second))
	}
	return conn, err
}

func read(c *tls.Conn) string {
	line, err := bufio.NewReaderSize(c, 4096).ReadString('\n')
	if err != nil {
		return "closed"
	}
	return line
}

func TestOwner(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "Galaxy Link")
	m := open(t, dir, 60000)
	m.next(t, "made")
	o := m.code(t)
	p := newPhone(t, "Galaxy S25")
	c, err := dial(o, p, nil)
	if err != nil {
		t.Fatal(err)
	}
	r := bufio.NewReader(c)
	fmt.Fprint(c, claim(o, p))
	if line, _ := r.ReadString('\n'); !strings.Contains(line, "pairWait") {
		t.Fatalf("got %q", line)
	}
	if got, want := m.next(t, "ask "), digits(o, p)+"|Galaxy S25"; got != want {
		t.Fatalf("digits: got %q, want %q", got, want)
	}
	if m.paired() {
		t.Fatal("saved before the owner agreed")
	}
	// Nobody else can join once a phone is being asked about.
	if late, err := dial(o, newPhone(t, "Late"), nil); err == nil {
		fmt.Fprint(late, claim(o, p))
		if got := read(late); got != "closed" {
			t.Fatalf("late phone heard %q", got)
		}
	}
	fmt.Fprintln(m.in, "yes")
	line, _ := r.ReadString('\n')
	var yes map[string]string
	if json.Unmarshal([]byte(line), &yes) != nil || yes["kind"] != "paired" || yes["proof"] != hex.EncodeToString(seal(o, p, "mac", yes["name"])) {
		t.Fatalf("answer %q", line)
	}
	m.next(t, "done Galaxy S25")
	m.next(t, "paired")
	for name, want := range map[string][]byte{"phone.der": p.cert.Certificate[0], "discovery.der": p.discovery} {
		if got, _ := os.ReadFile(filepath.Join(dir, name)); !bytes.Equal(got, want) {
			t.Fatalf("%s differs", name)
		}
	}
	checkIdentity(t, dir, o)
	// The same code does not work twice.
	if again, err := dial(o, p, nil); err == nil {
		fmt.Fprint(again, claim(o, p))
		if got := read(again); got != "closed" {
			t.Fatalf("used code answered %q", got)
		}
	}
	// A restart keeps the identity.
	before, _ := os.ReadFile(filepath.Join(dir, "mac.key"))
	open(t, dir, 60000).next(t, "ready")
	if after, _ := os.ReadFile(filepath.Join(dir, "mac.key")); !bytes.Equal(before, after) {
		t.Fatal("the key changed")
	}
}

// What Android and OpenSSL would check about the identity the Mac made for itself.
func checkIdentity(t *testing.T, dir string, o offer) {
	t.Helper()
	info, _ := os.Stat(dir)
	if info.Mode().Perm() != 0700 {
		t.Fatalf("folder mode %v", info.Mode())
	}
	files, _ := os.ReadDir(dir)
	if len(files) != 5 {
		t.Fatalf("files %v", files)
	}
	for _, f := range files {
		if i, _ := f.Info(); i.Mode().Perm() != 0600 {
			t.Fatalf("%s mode %v", f.Name(), i.Mode())
		}
	}
	der, _ := os.ReadFile(filepath.Join(dir, "mac.der"))
	text, _ := os.ReadFile(filepath.Join(dir, "mac.pem"))
	key, _ := os.ReadFile(filepath.Join(dir, "mac.key"))
	block, rest := pem.Decode(text)
	if block == nil || len(rest) != 0 || !bytes.Equal(block.Bytes, der) {
		t.Fatal("mac.pem differs from mac.der")
	}
	if h := sha256.Sum256(der); !bytes.Equal(h[:], o.mac) {
		t.Fatal("the code names another certificate")
	}
	c, err := x509.ParseCertificate(der)
	if err != nil || c.CheckSignature(c.SignatureAlgorithm, c.RawTBSCertificate, c.Signature) != nil {
		t.Fatalf("certificate: %v", err)
	}
	if c.Subject.CommonName != "Galaxy Link Mac" || !c.NotBefore.Before(time.Now().Add(-23*time.Hour)) || c.NotAfter.Before(time.Now().AddDate(19, 0, 0)) || c.NotAfter.Year() > 2049 {
		t.Fatalf("certificate says %v, %v to %v", c.Subject, c.NotBefore, c.NotAfter)
	}
	if _, err := tls.X509KeyPair(text, key); err != nil {
		t.Fatal(err)
	}
}

func TestOwnerSaysNo(t *testing.T) {
	m := open(t, t.TempDir(), 60000)
	m.next(t, "made")
	o, p := m.code(t), newPhone(t, "Galaxy S25")
	c, err := dial(o, p, nil)
	if err != nil {
		t.Fatal(err)
	}
	r := bufio.NewReader(c)
	fmt.Fprint(c, claim(o, p))
	r.ReadString('\n')
	m.next(t, "ask ")
	fmt.Fprintln(m.in, "no")
	if line, _ := r.ReadString('\n'); !strings.Contains(line, "pairNo") {
		t.Fatalf("got %q", line)
	}
	m.next(t, "expired")
	// Yes means nothing once the question is gone.
	fmt.Fprintln(m.in, "yes")
	m.quiet(t)
	if m.paired() {
		t.Fatal("saved a refused phone")
	}
}

func TestPhoneLeaves(t *testing.T) {
	m := open(t, t.TempDir(), 60000)
	m.next(t, "made")
	o, p := m.code(t), newPhone(t, "Galaxy S25")
	c, err := dial(o, p, nil)
	if err != nil {
		t.Fatal(err)
	}
	fmt.Fprint(c, claim(o, p))
	read(c)
	m.next(t, "ask ")
	c.Close()
	m.next(t, "expired")
	fmt.Fprintln(m.in, "yes")
	m.quiet(t)
	if m.paired() {
		t.Fatal("saved a phone that left")
	}
}

// None of these may ask the owner anything, or leave a file behind.
func TestHandshake(t *testing.T) {
	m := open(t, t.TempDir(), 60000)
	m.next(t, "made")
	o, p := m.code(t), newPhone(t, "Stranger")
	rsaLike, edKey, _ := ed25519.GenerateKey(rand.Reader)
	big384, _ := ecdsa.GenerateKey(elliptic.P384(), rand.Reader)
	two := p.cert
	two.Certificate = append(append([][]byte{}, p.cert.Certificate...), newPhone(t, "x").cert.Certificate[0])
	stolen := tls.Certificate{Certificate: p.cert.Certificate, PrivateKey: newPhone(t, "x").cert.PrivateKey}
	for name, change := range map[string]func(*tls.Config){
		"no certificate":      func(c *tls.Config) { c.Certificates = nil },
		"Ed25519 certificate": func(c *tls.Config) { c.Certificates = []tls.Certificate{selfSigned(t, rsaLike, edKey)} },
		"P-384 certificate":   func(c *tls.Config) { c.Certificates = []tls.Certificate{selfSigned(t, &big384.PublicKey, big384)} },
		"two certificates":    func(c *tls.Config) { c.Certificates = []tls.Certificate{two} },
		"someone else's certificate": func(c *tls.Config) {
			c.GetClientCertificate = func(*tls.CertificateRequestInfo) (*tls.Certificate, error) { return &stolen, nil }
		},
		"TLS 1.2":        func(c *tls.Config) { c.MinVersion, c.MaxVersion = tls.VersionTLS12, tls.VersionTLS12 },
		"no protocol":    func(c *tls.Config) { c.NextProtos = nil },
		"wrong protocol": func(c *tls.Config) { c.NextProtos = []string{"galaxylink-idle/1"} },
	} {
		c, err := dial(o, p, change)
		if err == nil {
			fmt.Fprint(c, claim(o, p))
			if got := read(c); got != "closed" {
				t.Errorf("%s: answered %q", name, got)
			}
			c.Close()
		}
		m.quiet(t)
	}
	if m.paired() {
		t.Fatal("saved a stranger")
	}
	// The honest phone still gets through afterwards.
	c, err := dial(o, p, nil)
	if err != nil {
		t.Fatal(err)
	}
	fmt.Fprint(c, claim(o, p))
	m.next(t, "ask ")
}

func TestProofs(t *testing.T) {
	for name, make := range map[string]func(o offer, p phone) string{
		"no secret":          func(o offer, p phone) string { o.secret = bytes.Repeat([]byte{0}, 16); return claim(o, p) },
		"another certificate": func(o offer, p phone) string { q := newPhone(t, p.name); q.discovery = p.discovery; return claim(o, q) },
		"another Mac":        func(o offer, p phone) string { o.mac = bytes.Repeat([]byte{1}, 32); return claim(o, p) },
		"another key":        func(o offer, p phone) string { return strings.Replace(claim(o, p), hex.EncodeToString(p.discovery), hex.EncodeToString(newPhone(t, "x").discovery), 1) },
		"another name":       func(o offer, p phone) string { return strings.Replace(claim(o, p), p.name, "Someone", 1) },
		"not a key":          func(o offer, p phone) string { p.discovery = p.discovery[:90]; return claim(o, p) },
		"not JSON":           func(offer, phone) string { return "hello\n" },
		"another message":    func(offer, phone) string { return "{\"kind\":\"pong\"}\n" },
	} {
		t.Run(name, func(t *testing.T) {
			m := open(t, t.TempDir(), 60000)
			m.next(t, "made")
			o, p := m.code(t), newPhone(t, "Stranger")
			for try := 1; try <= 3; try++ {
				c, err := dial(o, p, nil)
				if err != nil {
					t.Fatal(err)
				}
				fmt.Fprint(c, make(o, p))
				if got := read(c); got != "closed" && !strings.Contains(got, "pairNo") {
					t.Fatalf("answered %q", got)
				}
				c.Close()
				if try < 3 {
					m.quiet(t)
				}
			}
			// Three wrong tries withdraw the code, even for the real phone.
			m.next(t, "expired")
			if c, err := dial(o, p, nil); err == nil {
				fmt.Fprint(c, claim(o, p))
				if got := read(c); got != "closed" {
					t.Fatalf("a withdrawn code answered %q", got)
				}
			}
			if m.paired() {
				t.Fatal("saved a stranger")
			}
		})
	}
}

func TestFlood(t *testing.T) {
	m := open(t, t.TempDir(), 60000)
	m.next(t, "made")
	o, p := m.code(t), newPhone(t, "Galaxy S25")
	// A line that never ends.
	c, err := dial(o, p, nil)
	if err != nil {
		t.Fatal(err)
	}
	c.Write(bytes.Repeat([]byte("a"), 200000))
	if got := read(c); got != "closed" {
		t.Fatalf("answered %q", got)
	}
	// Many idle connections do not stop the owner's phone for longer than their ten seconds.
	for i := 0; i < 40; i++ {
		raw, err := net.DialTimeout("tcp4", o.address, time.Second)
		if err == nil {
			defer raw.Close()
		}
	}
	time.Sleep(10500 * time.Millisecond)
	c, err = dial(o, p, nil)
	if err != nil {
		t.Fatal(err)
	}
	fmt.Fprint(c, claim(o, p))
	m.next(t, "ask ")
}

func TestTime(t *testing.T) {
	m := open(t, t.TempDir(), 1500)
	m.next(t, "made")
	o, p := m.code(t), newPhone(t, "Galaxy S25")
	m.next(t, "expired")
	if c, err := dial(o, p, nil); err == nil {
		fmt.Fprint(c, claim(o, p))
		if got := read(c); got != "closed" {
			t.Fatalf("an old code answered %q", got)
		}
	}
	// The question has the same limit as the code.
	o = m.code(t)
	c, err := dial(o, p, nil)
	if err != nil {
		t.Fatal(err)
	}
	fmt.Fprint(c, claim(o, p))
	m.next(t, "ask ")
	m.next(t, "expired")
	fmt.Fprintln(m.in, "yes")
	m.quiet(t)
	if m.paired() {
		t.Fatal("saved after the time ran out")
	}
	// A new code has a new secret, and the old one is worthless against it.
	fresh := m.code(t)
	if bytes.Equal(fresh.secret, o.secret) {
		t.Fatal("the secret repeated")
	}
	stale := fresh
	stale.secret = o.secret
	c, err = dial(fresh, p, nil)
	if err != nil {
		t.Fatal(err)
	}
	fmt.Fprint(c, claim(stale, p))
	if got := read(c); !strings.Contains(got, "pairNo") {
		t.Fatalf("answered %q", got)
	}
	fmt.Fprintln(m.in, "end")
	m.next(t, "off")
}

func TestDamagedIdentity(t *testing.T) {
	for _, left := range []string{"mac.pem", "phone.der"} {
		dir := t.TempDir()
		os.WriteFile(filepath.Join(dir, left), []byte("x"), 0600)
		open(t, dir, 1000).next(t, "broken")
		if _, err := os.Stat(filepath.Join(dir, "mac.key")); err == nil {
			t.Fatal("replaced an identity")
		}
	}
}
