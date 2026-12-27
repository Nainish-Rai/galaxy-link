package peer

import (
	"bufio"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"fmt"
	"math/big"
	"net"
	"net/http"
	"sync/atomic"
	"testing"
	"time"
)

// An unpaired peer's certificate names URLs. Evaluating trust would fetch them on the main queue.
func TestCertificateURLs(t *testing.T) {
	r := launch(t, "PRIVATE KEY")
	ch := r.events()
	next(t, ch, ready, 5*time.Second)
	l, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer l.Close()
	var hits atomic.Int32
	go http.Serve(l, http.HandlerFunc(func(http.ResponseWriter, *http.Request) {
		hits.Add(1)
		time.Sleep(10 * time.Second)
	}))

	signer, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	key, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	serial := time.Now().UnixNano()
	issuer := &x509.Certificate{SerialNumber: big.NewInt(serial), Subject: pkix.Name{CommonName: fmt.Sprint("Stranger ", serial)},
		NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour), IsCA: true, BasicConstraintsValid: true}
	leaf := &x509.Certificate{SerialNumber: big.NewInt(serial + 1), Subject: pkix.Name{CommonName: "leaf"},
		NotBefore: issuer.NotBefore, NotAfter: issuer.NotAfter,
		IssuingCertificateURL: []string{fmt.Sprintf("http://%s/%d.cer", l.Addr(), serial)},
		OCSPServer:            []string{fmt.Sprintf("http://%s/ocsp%d", l.Addr(), serial)}}
	der, err := x509.CreateCertificate(rand.Reader, leaf, issuer, &key.PublicKey, signer)
	if err != nil {
		t.Fatal(err)
	}

	phone := mustDial(t, r.wifi, client(r.phone))
	next(t, ch, wifiUp, 3*time.Second)
	in := bufio.NewReader(phone)
	in.ReadString('\n')
	refused := make(chan error, 1)
	go func() {
		c, err := dial(r.bluetooth, client(tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key}))
		if err == nil {
			c.SetDeadline(time.Now().Add(8 * time.Second))
			_, err = c.Read(make([]byte, 1))
			c.Close()
		}
		refused <- err
	}()
	time.Sleep(150 * time.Millisecond)
	start := time.Now()
	fmt.Fprintln(r.in, `{"kind":"probe"}`)
	phone.SetDeadline(time.Now().Add(8 * time.Second))
	if _, err := in.ReadString('\n'); err != nil || time.Since(start) > time.Second {
		t.Fatalf("the paired phone waited %v: %v", time.Since(start), err)
	}
	if err := <-refused; err == nil {
		t.Fatal("an unpaired certificate was accepted")
	}
	time.Sleep(time.Second)
	if n := hits.Load(); n != 0 {
		t.Fatalf("%d requests to a URL chosen by an unpaired peer", n)
	}
}
