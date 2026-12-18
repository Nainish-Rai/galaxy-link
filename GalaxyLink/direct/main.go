// Galaxy Link uses a WebRTC data channel for its direct Internet path.
// Device authentication still happens over the same pinned TLS session as LAN and BLE.
package main

import (
	"bufio"
	"context"
	"crypto/ecdsa"
	"crypto/hkdf"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"encoding/json"
	"errors"
	"fmt"
	"github.com/pion/ice/v4"
	"github.com/pion/transport/v5"
	"github.com/pion/transport/v5/stdnet"
	"github.com/pion/webrtc/v4"
	"io"
	"net"
	"os"
	"path/filepath"
	"time"
)

type config struct {
	Port              int
	Key               []byte
	IPs, Signal, Stun []string
	mac               bool
}

func macConfig(dir string) (config, error) {
	c := config{mac: true, Port: 49389}
	id, err := tls.LoadX509KeyPair(filepath.Join(dir, "mac.pem"), filepath.Join(dir, "mac.key"))
	if err != nil {
		return c, err
	}
	raw, err := os.ReadFile(filepath.Join(dir, "discovery.der"))
	if err != nil {
		return c, err
	}
	pub, err := x509.ParsePKIXPublicKey(raw)
	if err != nil {
		return c, err
	}
	priv, ok := id.PrivateKey.(*ecdsa.PrivateKey)
	if !ok {
		return c, errors.New("invalid signing key")
	}
	remote, ok := pub.(*ecdsa.PublicKey)
	if !ok {
		return c, errors.New("invalid discovery key")
	}
	key, err := priv.ECDH()
	if err != nil {
		return c, err
	}
	phone, err := remote.ECDH()
	if err != nil {
		return c, err
	}
	c.Key, err = key.ECDH(phone)
	return c, err
}

func (c config) derive(label string) []byte {
	data, err := hkdf.Key(sha256.New, c.Key, nil, "Galaxy Link discovery v1 "+label, 32)
	if err != nil {
		panic("key derivation")
	}
	return data
}

// Android limits route enumeration. Use only addresses the platform reports
// for this app's validated default cellular network.
type mobileNet struct {
	stdnet.Net
	iface *transport.Interface
}

func (m *mobileNet) Interfaces() ([]*transport.Interface, error) {
	return []*transport.Interface{m.iface}, nil
}
func (m *mobileNet) InterfaceByName(name string) (*transport.Interface, error) {
	if name == m.iface.Name {
		return m.iface, nil
	}
	return nil, transport.ErrInterfaceNotFound
}
func (m *mobileNet) InterfaceByIndex(i int) (*transport.Interface, error) {
	if i == m.iface.Index {
		return m.iface, nil
	}
	return nil, transport.ErrInterfaceNotFound
}
func (c config) peer() (*webrtc.PeerConnection, error) {
	var se webrtc.SettingEngine
	se.SetICEMulticastDNSMode(ice.MulticastDNSModeDisabled)
	se.SetNetworkTypes([]webrtc.NetworkType{webrtc.NetworkTypeUDP4, webrtc.NetworkTypeUDP6})
	se.SetICETimeouts(12*time.Second, 22*time.Second, 6*time.Second)
	se.SetSTUNGatherTimeout(3 * time.Second)
	se.DetachDataChannels()
	se.EnableDataChannelBlockWrite(true)
	// Do not attempt connections to private networks suggested by remote signaling.
	se.SetRemoteIPFilter(func(ip net.IP) bool { return ip.IsGlobalUnicast() && !ip.IsPrivate() })
	stun := "stun.l.google.com"
	if c.mac {
		se.SetInterfaceFilter(func(name string) bool { return len(name) >= 3 && name[:2] == "en" })
	} else {
		iface := transport.NewInterface(net.Interface{Index: 1, MTU: 1400, Name: "cellular", Flags: net.FlagUp | net.FlagRunning})
		for _, v := range c.IPs {
			ip := net.ParseIP(v)
			if ip == nil || !ip.IsGlobalUnicast() {
				continue
			}
			bits := 128
			if ip.To4() != nil {
				bits = 32
			}
			iface.AddAddress(&net.IPNet{IP: ip, Mask: net.CIDRMask(bits, bits)})
		}
		se.SetNet(&mobileNet{iface: iface})
		stun = ""
		for _, a := range c.Stun {
			if ip := net.ParseIP(a); ip.To4() != nil {
				stun = a
				break
			}
		}
	}
	conf := webrtc.Configuration{}
	if stun != "" {
		conf.ICEServers = []webrtc.ICEServer{{URLs: []string{"stun:" + stun + ":19302"}}}
	}
	return webrtc.NewAPI(webrtc.WithSettingEngine(se)).NewPeerConnection(conf)
}

func (c config) run(ctx context.Context) error {
	conn, err := c.signaling(ctx)
	if err != nil {
		return errors.New("offline")
	}
	defer conn.CloseNow()
	stop := heartbeat(ctx, conn)
	defer stop()
	fmt.Println("looking")
	var request packet
	if c.mac {
		request, err = c.read(ctx, conn, "OFFER", "")
		if err != nil {
			return err
		}
	}
	fmt.Println("connecting")
	limit, cancel := context.WithTimeout(ctx, 35*time.Second)
	defer cancel()
	pc, err := c.peer()
	if err != nil {
		return err
	}
	defer pc.Close()
	opened := make(chan io.ReadWriteCloser, 1)
	closed := make(chan struct{}, 1)
	finish := func() {
		select {
		case closed <- struct{}{}:
		default:
		}
	}
	pc.OnConnectionStateChange(func(s webrtc.PeerConnectionState) {
		if s == webrtc.PeerConnectionStateFailed || s == webrtc.PeerConnectionStateClosed {
			finish()
		}
	})
	channel := func(dc *webrtc.DataChannel) {
		dc.OnOpen(func() {
			r, e := dc.Detach()
			if e != nil {
				finish()
				return
			}
			select {
			case opened <- r:
			default:
				r.Close()
			}
		})
	}
	var local webrtc.SessionDescription
	if c.mac {
		pc.OnDataChannel(channel)
		if err = pc.SetRemoteDescription(request.SDP); err != nil {
			return err
		}
		local, err = pc.CreateAnswer(nil)
	} else {
		dc, e := pc.CreateDataChannel("galaxylink", nil)
		if e != nil {
			return e
		}
		channel(dc)
		local, err = pc.CreateOffer(nil)
	}
	if err != nil {
		return err
	}
	gathered := webrtc.GatheringCompletePromise(pc)
	if err = pc.SetLocalDescription(local); err != nil {
		return err
	}
	select {
	case <-limit.Done():
		return limit.Err()
	case <-gathered:
	}
	request.SDP = *pc.LocalDescription()
	if err = c.write(limit, conn, &request); err != nil {
		return err
	}
	if !c.mac {
		answer, e := c.read(limit, conn, "ANSWER", request.ID)
		if e != nil {
			return e
		}
		if err = pc.SetRemoteDescription(answer.SDP); err != nil {
			return err
		}
	}
	var dc io.ReadWriteCloser
	select {
	case dc = <-opened:
	case <-closed:
		return errors.New("closed")
	case <-limit.Done():
		return limit.Err()
	}
	defer dc.Close()
	stop()
	conn.CloseNow()
	pair, err := pc.SCTP().Transport().ICETransport().GetSelectedCandidatePair()
	if err != nil || pair == nil || pair.Local.Typ == webrtc.ICECandidateTypeRelay || pair.Remote.Typ == webrtc.ICECandidateTypeRelay {
		return errors.New("no direct path")
	}
	localSocket, err := net.DialTimeout("tcp4", fmt.Sprintf("127.0.0.1:%d", c.Port), 3*time.Second)
	if err != nil {
		return err
	}
	defer localSocket.Close()
	fmt.Println("direct")
	go func() {
		defer finish()
		buf := make([]byte, 8192)
		for {
			n, e := localSocket.Read(buf)
			if n > 0 {
				if _, err := dc.Write(buf[:n]); err != nil {
					return
				}
			}
			if e != nil {
				return
			}
		}
	}()
	go func() { defer finish(); io.Copy(localSocket, dc) }()
	select {
	case <-closed:
	case <-ctx.Done():
	}
	return nil
}

func main() {
	var c config
	var err error
	input := bufio.NewReader(os.Stdin)
	if len(os.Args) == 2 {
		c, err = macConfig(os.Args[1])
	} else {
		var data []byte
		data, err = input.ReadBytes('\n')
		if err == nil {
			err = json.Unmarshal(data, &c)
		}
	}
	if err != nil || len(c.Key) != 32 || c.Port <= 0 || c.Port > 65535 {
		fmt.Println("failed")
		return
	}
	ctx, cancel := context.WithCancel(context.Background())
	go func() { io.Copy(io.Discard, input); cancel() }()
	pause := 3 * time.Second
	for ctx.Err() == nil {
		start := time.Now()
		err = c.run(ctx)
		if !c.mac {
			return
		}
		if ctx.Err() != nil {
			return
		}
		if err != nil {
			fmt.Println("offline")
		}
		if err == nil || time.Since(start) > time.Minute {
			pause = 2 * time.Second
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(pause):
		}
		pause = min(45*time.Second, pause*2)
	}
}
