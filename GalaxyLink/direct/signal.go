package main

import (
	"context"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"github.com/coder/websocket"
	"github.com/coder/websocket/wsjson"
	"github.com/pion/webrtc/v4"
	"net"
	"net/http"
	"net/url"
	"strings"
	"time"
)

// Only connection setup is exchanged through PeerServer. A signature from the
// USB-provisioned discovery pair binds the public candidates and DTLS fingerprint.
type packet struct {
	ID            string                    `json:"connectionId"`
	SDP           webrtc.SessionDescription `json:"sdp"`
	Timestamp     int64                     `json:"at"`
	Proof         string                    `json:"proof"`
	Type          string                    `json:"type"`
	Label         string                    `json:"label"`
	Serialization string                    `json:"serialization"`
	Reliable      bool                      `json:"reliable"`
}
type envelope struct {
	Type    string `json:"type"`
	Src     string `json:"src,omitempty"`
	Dst     string `json:"dst,omitempty"`
	Payload packet `json:"payload"`
}

func (c config) id(mac bool) string {
	key := "phone"
	if mac {
		key = "mac"
	}
	return hex.EncodeToString(c.derive("id " + key)[:16])
}

func (c config) signaling(ctx context.Context) (*websocket.Conn, error) {
	timeout, cancel := context.WithTimeout(ctx, 15*time.Second)
	defer cancel()
	opts := &websocket.DialOptions{}
	if !c.mac {
		// Use Android's current system DNS answers. TLS still verifies the server hostname.
		tr := &http.Transport{TLSHandshakeTimeout: 8 * time.Second, DialContext: func(dc context.Context, network, addr string) (net.Conn, error) {
			if addr != "0.peerjs.com:443" {
				return nil, errors.New("unexpected peer server")
			}
			d := net.Dialer{Timeout: 4 * time.Second}
			for _, ip := range c.Signal {
				if net.ParseIP(ip) == nil {
					continue
				}
				sock, e := d.DialContext(dc, "tcp", net.JoinHostPort(ip, "443"))
				if e == nil {
					return sock, nil
				}
			}
			return nil, errors.New("discovery unavailable")
		}}
		opts.HTTPClient = &http.Client{Transport: tr}
	}
	q := url.Values{"id": {c.id(c.mac)}, "token": {rand.Text()}, "key": {"peerjs"}, "version": {"1.5.5"}}
	conn, _, err := websocket.Dial(timeout, "wss://0.peerjs.com/peerjs?"+q.Encode(), opts)
	if err != nil {
		return nil, errors.New("discovery unavailable")
	}
	conn.SetReadLimit(65536)
	var opening struct{ Type string }
	if err = wsjson.Read(timeout, conn, &opening); err != nil || opening.Type != "OPEN" {
		conn.CloseNow()
		return nil, errors.New("discovery not ready")
	}
	return conn, nil
}

func heartbeat(ctx context.Context, conn *websocket.Conn) context.CancelFunc {
	live, stop := context.WithCancel(ctx)
	go func() {
		t := time.NewTicker(5 * time.Second)
		defer t.Stop()
		for {
			select {
			case <-live.Done():
				return
			case <-t.C:
				tick, cancel := context.WithTimeout(live, 4*time.Second)
				err := wsjson.Write(tick, conn, map[string]string{"type": "HEARTBEAT"})
				cancel()
				if err != nil {
					conn.CloseNow()
					return
				}
			}
		}
	}()
	return stop
}

// Exclude private host addresses from Internet signaling. STUN mappings
// and public IPv6 hosts are sufficient for a direct route.
func publicSDP(raw string) string {
	var lines []string
	for _, line := range strings.Split(raw, "\r\n") {
		if strings.HasPrefix(line, "a=candidate:") {
			f := strings.Fields(line)
			if len(f) < 8 {
				continue
			}
			ip := net.ParseIP(f[4])
			if ip == nil || !ip.IsGlobalUnicast() || ip.IsPrivate() || f[7] == "relay" {
				continue
			}
			for i := 8; i+1 < len(f); i += 2 {
				if f[i] == "raddr" {
					f[i+1] = "0.0.0.0"
				}
				if f[i] == "rport" {
					f[i+1] = "0"
				}
			}
			line = strings.Join(f, " ")
		}
		lines = append(lines, line)
	}
	return strings.Join(lines, "\r\n")
}

func (c config) proof(p packet) string {
	h := hmac.New(sha256.New, c.derive("authenticate SDP"))
	h.Write([]byte(p.SDP.Type.String() + "\x00" + p.ID + "\x00" + time.Unix(p.Timestamp, 0).UTC().Format(time.RFC3339) + "\x00" + p.SDP.SDP))
	return hex.EncodeToString(h.Sum(nil))
}

func (c config) write(ctx context.Context, conn *websocket.Conn, p *packet) error {
	if !c.mac {
		p.ID = "dc_" + rand.Text()
	}
	p.Type = "data"
	p.Label = "galaxylink"
	p.Serialization = "raw"
	p.Reliable = true
	p.Timestamp = time.Now().Unix()
	p.SDP.SDP = publicSDP(p.SDP.SDP)
	p.Proof = c.proof(*p)
	return wsjson.Write(ctx, conn, envelope{Type: strings.ToUpper(p.SDP.Type.String()), Dst: c.id(!c.mac), Payload: *p})
}

func (c config) valid(p packet, kind, id string) bool {
	return len(p.ID) > 3 && len(p.ID) < 100 && (id == "" || p.ID == id) &&
		strings.ToUpper(p.SDP.Type.String()) == kind &&
		p.Timestamp > time.Now().Unix()-50 && p.Timestamp < time.Now().Unix()+30 &&
		hmac.Equal([]byte(p.Proof), []byte(c.proof(p)))
}

func (c config) read(ctx context.Context, conn *websocket.Conn, kind, id string) (packet, error) {
	for {
		var e envelope
		if err := wsjson.Read(ctx, conn, &e); err != nil {
			return packet{}, errors.New("waiting for discovery")
		}
		if e.Type == "EXPIRE" || e.Type == "ERROR" {
			return packet{}, errors.New("peer unavailable")
		}
		if e.Type == kind && e.Src == c.id(!c.mac) && c.valid(e.Payload, kind, id) {
			return e.Payload, nil
		}
	}
}
