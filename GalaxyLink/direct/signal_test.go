package main

import (
	"context"
	"crypto/rand"
	"github.com/pion/webrtc/v4"
	"net"
	"os"
	"strings"
	"testing"
	"time"
)

func TestBoundDiscovery(t *testing.T) {
	c := config{Key: make([]byte, 32)}
	rand.Read(c.Key)
	p := packet{ID: "dc_sample", Timestamp: time.Now().Unix(), SDP: webrtc.SessionDescription{Type: webrtc.SDPTypeAnswer, SDP: "answer"}}
	p.Proof = c.proof(p)
	if !c.valid(p, "ANSWER", p.ID) {
		t.Fatal("reject own packet")
	}
	if c.valid(p, "ANSWER", "dc_wrong") || c.valid(p, "OFFER", p.ID) {
		t.Fatal("wrong direction or request")
	}
	p.SDP.SDP += "changed"
	if c.valid(p, "ANSWER", p.ID) {
		t.Fatal("modified signal accepted")
	}
	p.Timestamp -= 100
	p.Proof = c.proof(p)
	if c.valid(p, "ANSWER", p.ID) {
		t.Fatal("old packet accepted")
	}
}
func TestFilter(t *testing.T) {
	lines := publicSDP("v=0\r\na=candidate:1 1 udp 1 192.168.9.1 1234 typ host\r\na=candidate:2 1 udp 2 203.0.113.2 4321 typ srflx raddr 192.168.1.2 rport 12345\r\na=candidate:3 1 udp 3 203.0.113.1 1234 typ relay\r\n")
	if strings.Contains(lines, "192.168.") || strings.Contains(lines, "relay") || !strings.Contains(lines, "typ srflx") {
		t.Fatal("failed candidate filter")
	}
}
func TestLiveSetup(t *testing.T) {
	if os.Getenv("DISCOVERY_CHECK") != "1" {
		t.Skip("requires public discovery")
	}
	key := make([]byte, 32)
	rand.Read(key)
	a := config{Key: key, mac: true}
	b := config{Key: key}
	ctx, cancel := context.WithTimeout(context.Background(), 18*time.Second)
	defer cancel()
	addrs, err := net.LookupHost("0.peerjs.com")
	if err != nil {
		t.Fatal("dns")
	}
	b.Signal = addrs
	c, err := a.signaling(ctx)
	if err != nil {
		t.Fatal("mac", err)
	}
	defer c.CloseNow()
	d, err := b.signaling(ctx)
	if err != nil {
		t.Fatal("phone", err)
	}
	defer d.CloseNow()
	pc, err := a.peer()
	if err != nil {
		t.Fatal(err)
	}
	defer pc.Close()
	pc.CreateDataChannel("galaxylink", nil)
	offer, err := pc.CreateOffer(nil)
	if err != nil {
		t.Fatal(err)
	}
	p := packet{SDP: offer}
	if err = b.write(ctx, d, &p); err != nil {
		t.Fatal("write")
	}
	_, err = a.read(ctx, c, "OFFER", "")
	if err != nil {
		t.Fatal("no signed offer returned", err)
	}
}
