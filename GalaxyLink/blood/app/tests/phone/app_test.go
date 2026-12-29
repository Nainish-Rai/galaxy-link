// Package phone plays the Galaxy against the real Mac app.
package phone

import (
	"bufio"
	"bytes"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"image"
	"image/color"
	"image/jpeg"
	"image/png"
	"math/big"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

type frame = map[string]any

const modern = `{"kind":"status","battery":71,"alerts":true,"auto":true,"previews":true,"clipboard":true,"continuity":true,"v2":true,"drop":true,"replies":true,"handoff":true,"photos":true,"webcam":true,"hotspot":true,"dismiss":true}`
const legacy = `{"kind":"status","battery":64,"alerts":true,"auto":true,"previews":true,"clipboard":true}`

type mac struct {
	t           *testing.T
	dir, port   string
	phone, cert tls.Certificate
	cmd         *exec.Cmd
	conn        *tls.Conn
	frames      chan frame
}

func check(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

func identity(t *testing.T, id int64) (tls.Certificate, []byte) {
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	check(t, err)
	template := &x509.Certificate{SerialNumber: big.NewInt(id), NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour)}
	der, err := x509.CreateCertificate(rand.Reader, template, template, &key.PublicKey, key)
	check(t, err)
	raw, err := x509.MarshalPKCS8PrivateKey(key)
	check(t, err)
	return tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key}, pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: raw})
}

func lan(t *testing.T) string {
	addrs, _ := net.InterfaceAddrs()
	for _, a := range addrs {
		if n, ok := a.(*net.IPNet); ok && n.IP.To4() != nil && n.IP.IsPrivate() {
			return n.IP.String()
		}
	}
	t.Skip("needs a private IPv4 address")
	return ""
}

func start(t *testing.T) *mac {
	m := &mac{t: t, dir: t.TempDir(), port: "57410"}
	var key []byte
	m.cert, key = identity(t, 1)
	m.phone, _ = identity(t, 2)
	for name, data := range map[string][]byte{
		"mac.pem": pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: m.cert.Certificate[0]}),
		"mac.key": key, "mac.der": m.cert.Certificate[0], "phone.der": m.phone.Certificate[0],
		"helper": []byte("#!/bin/sh\necho looking\ncat >/dev/null\n"),
	} {
		check(t, os.WriteFile(filepath.Join(m.dir, name), data, 0700))
	}
	check(t, os.Mkdir(filepath.Join(m.dir, "downloads"), 0700))
	// Pages wait for a click here, so that no test opens the browser.
	m.cmd = exec.Command(os.Getenv("SMOKE"), "-ReviewHandoffPages", "YES")
	m.cmd.Env = append(os.Environ(), "GL_SMOKE_DIR="+m.dir, "GL_SMOKE_PORT="+m.port, "GL_SMOKE_COMMANDS=1")
	m.cmd.Stderr = os.Stderr
	check(t, m.cmd.Start())
	t.Cleanup(func() {
		m.cmd.Process.Kill()
		m.cmd.Wait()
		exec.Command("defaults", "delete", "local.galaxylink.smoke.prefs").Run()
	})
	return m
}

// connect replaces the current connection, as a phone that roamed would.
func (m *mac) connect() {
	m.t.Helper()
	config := &tls.Config{Certificates: []tls.Certificate{m.phone}, MinVersion: tls.VersionTLS13, InsecureSkipVerify: true, NextProtos: []string{"galaxylink-idle/1"}}
	address := lan(m.t) + ":" + m.port
	deadline := time.Now().Add(8 * time.Second)
	for {
		conn, err := tls.Dial("tcp4", address, config)
		if err == nil {
			m.conn = conn
			break
		}
		if time.Now().After(deadline) {
			m.t.Fatal(err)
		}
		time.Sleep(20 * time.Millisecond)
	}
	frames, conn := make(chan frame, 4096), m.conn
	m.frames = frames
	go func() {
		in := bufio.NewReaderSize(conn, 1<<18)
		for {
			line, err := in.ReadBytes('\n')
			if err != nil {
				close(frames)
				return
			}
			var f frame
			json.Unmarshal(line, &f)
			if f["kind"] == "ping" {
				fmt.Fprintln(conn, `{"kind":"pong"}`)
			} else if f["kind"] != "route" {
				frames <- f
			}
		}
	}()
}

func (m *mac) say(line string) { fmt.Fprintln(m.conn, line) }
func (m *mac) send(f frame) {
	b, _ := json.Marshal(f)
	m.conn.Write(append(b, '\n'))
}

// expect returns the next frame, which must be of this kind.
func (m *mac) expect(kind string) frame {
	m.t.Helper()
	select {
	case f, ok := <-m.frames:
		if !ok || f["kind"] != kind {
			m.t.Fatalf("wanted %s, got %v", kind, f)
		}
		return f
	case <-time.After(5 * time.Second):
		m.t.Fatalf("no %s", kind)
	}
	return nil
}

func (m *mac) quiet(d time.Duration) {
	m.t.Helper()
	select {
	case f := <-m.frames:
		m.t.Fatalf("unexpected %v", f)
	case <-time.After(d):
	}
}

func (m *mac) do(command string) {
	m.t.Helper()
	path := filepath.Join(m.dir, "command")
	// The app removes a command when it takes it. Writing over an earlier one would lose it.
	for end := time.Now().Add(5 * time.Second); time.Now().Before(end); time.Sleep(10 * time.Millisecond) {
		if _, err := os.Stat(path); os.IsNotExist(err) {
			break
		}
	}
	check(m.t, os.WriteFile(path+".new", []byte(command+"\n"), 0600))
	check(m.t, os.Rename(path+".new", path))
}

// seen returns what the command says the app shows.
func (m *mac) seen(command string) string {
	m.t.Helper()
	path := filepath.Join(m.dir, "seen")
	os.Remove(path)
	m.do(command)
	for end := time.Now().Add(5 * time.Second); time.Now().Before(end); time.Sleep(20 * time.Millisecond) {
		if b, err := os.ReadFile(path); err == nil {
			return string(b)
		}
	}
	m.t.Fatalf("no answer to %s", command)
	return ""
}

// until waits for status.json to say so.
func (m *mac) until(key string, want any) frame {
	m.t.Helper()
	var s frame
	for end := time.Now().Add(5 * time.Second); time.Now().Before(end); time.Sleep(20 * time.Millisecond) {
		raw, _ := os.ReadFile(filepath.Join(m.dir, "status.json"))
		s = nil
		json.Unmarshal(raw, &s)
		if s[key] == want {
			return s
		}
	}
	m.t.Fatalf("%s stayed %v, wanted %v", key, s[key], want)
	return nil
}

func (m *mac) board(args ...string) string {
	out, err := exec.Command(os.Getenv("BOARD"), args...).Output()
	check(m.t, err)
	return strings.TrimSpace(string(out))
}

func uuid(n int) string { return fmt.Sprintf("0b0c8e6a-1f1e-4d7a-9a52-3d3e1f6a%04x", n) }

func (m *mac) upload(id, name string, data []byte, document bool) {
	m.t.Helper()
	m.send(frame{"kind": "dropStart", "id": id, "name": name, "size": len(data), "document": document})
	at := 0
	for {
		ack := m.expect("dropAck")
		if ack["id"] != id || ack["offset"] != float64(at) || ack["done"] != false {
			m.t.Fatalf("at %d: %v", at, ack)
		}
		if at == len(data) {
			break
		}
		end := min(at+32768, len(data))
		m.send(frame{"kind": "dropChunk", "id": id, "offset": at, "data": base64.StdEncoding.EncodeToString(data[at:end])})
		at = end
	}
	sum := sha256.Sum256(data)
	m.send(frame{"kind": "dropEnd", "id": id, "sha256": hex.EncodeToString(sum[:])})
	if ack := m.expect("dropAck"); ack["done"] != true {
		m.t.Fatal(ack)
	}
}

func picture(w, h int) image.Image {
	img := image.NewRGBA(image.Rect(0, 0, w, h))
	for y := range h {
		for x := range w {
			img.Set(x, y, color.RGBA{uint8(x), uint8(y), uint8(x * y), 255})
		}
	}
	return img
}

func jpg(w, h int) string {
	var b bytes.Buffer
	jpeg.Encode(&b, picture(w, h), nil)
	return base64.StdEncoding.EncodeToString(b.Bytes())
}

func (m *mac) greet(status string) {
	m.t.Helper()
	probe := m.expect("probe")
	if probe["continuity"] != true || probe["v2"] != true || probe["pairingAddress"] != "" {
		m.t.Fatal(probe)
	}
	m.say(status)
}

func TestModernPhone(t *testing.T) {
	m := start(t)
	m.connect()
	m.greet(modern)
	s := m.until("v2", true)
	for _, key := range []string{"continuity", "dropEnabled", "handoffEnabled", "photosEnabled", "webcamReady", "hotspotEnabled"} {
		if s[key] != true {
			t.Errorf("%s is %v", key, s[key])
		}
	}

	t.Run("text", func(t *testing.T) {
		m.t = t
		m.board("from the Mac 🌎")
		if f := m.expect("clip"); f["text"] != "from the Mac 🌎" {
			t.Fatal(f)
		}
		m.say(`{"kind":"ack"}`)
		m.until("clipAcks", 1.0)
		m.say(`{"kind":"clip","text":"from the phone"}`)
		m.expect("ack")
		if got := m.board(); got != "from the phone" {
			t.Fatal(got)
		}
		m.quiet(900 * time.Millisecond)
	})
	t.Run("a pasteboard cleared before it is written", func(t *testing.T) {
		m.t = t
		for i := range 3 {
			text := fmt.Sprint("late copy ", string(rune('a'+i)))
			m.board("-slow", text)
			if f := m.expect("clip"); f["text"] != text {
				t.Fatal(f)
			}
		}
		m.quiet(900 * time.Millisecond)
	})
	t.Run("picture", func(t *testing.T) {
		m.t = t
		var b bytes.Buffer
		png.Encode(&b, picture(640, 480))
		m.send(frame{"kind": "image", "id": uuid(1), "start": true})
		for at := 0; at < b.Len(); at += 32768 {
			end := min(at+32768, b.Len())
			m.send(frame{"kind": "image", "id": uuid(1), "offset": at, "size": b.Len(), "data": base64.StdEncoding.EncodeToString(b.Bytes()[at:end])})
		}
		if f := m.expect("ack"); f["image"] != uuid(1) || m.board() != "<picture>" {
			t.Fatal(f)
		}
	})
	t.Run("files both ways", func(t *testing.T) {
		m.t = t
		data := make([]byte, 100_000)
		rand.Read(data)
		m.upload(uuid(2), "holiday notes.bin", data, false)
		m.upload(uuid(3), "letter.txt", []byte("Dear Mac"), true)
		m.upload(uuid(4), "letter.txt", []byte("Dear Mac, again"), false)
		got, err := os.ReadFile(filepath.Join(m.dir, "downloads/Galaxy Link/holiday notes.bin"))
		if err != nil || !bytes.Equal(got, data) {
			t.Fatal("file differs", err)
		}
		files, _ := os.ReadDir(filepath.Join(m.dir, "downloads/Galaxy Link"))
		if len(files) != 3 {
			t.Fatal(files)
		}
		out := filepath.Join(m.dir, "from mac.bin")
		check(t, os.WriteFile(out, data, 0600))
		m.do("send " + out)
		begin := m.expect("dropStart")
		if begin["name"] != "from mac.bin" || begin["size"] != 100000.0 {
			t.Fatal(begin)
		}
		var back []byte
		ack := func(done bool) {
			m.send(frame{"kind": "dropAck", "id": begin["id"], "offset": len(back), "done": done})
		}
		ack(false)
		for len(back) < len(data) {
			f := m.expect("dropChunk")
			piece, _ := base64.StdEncoding.DecodeString(f["data"].(string))
			back = append(back, piece...)
			ack(false)
		}
		sum := sha256.Sum256(data)
		if end := m.expect("dropEnd"); !bytes.Equal(back, data) || end["sha256"] != hex.EncodeToString(sum[:]) {
			t.Fatal("changed on the way")
		}
		ack(true)
		m.until("dropSending", false)
	})
	t.Run("handoff", func(t *testing.T) {
		m.t = t
		m.send(frame{"kind": "handoff", "id": uuid(5), "at": time.Now().UnixMilli(), "url": "https://example.com/page"})
		if f := m.expect("handoffResult"); f["ok"] != true {
			t.Fatal(f)
		}
		m.until("webpagePending", true)
	})
	t.Run("notices", func(t *testing.T) {
		m.t = t
		id := base64.StdEncoding.EncodeToString(bytes.Repeat([]byte{7}, 32))
		m.send(frame{"kind": "notice", "id": id, "title": "Chat", "body": "Lunch?", "replyToken": uuid(6), "dismissToken": uuid(7)})
		m.send(frame{"kind": "notice", "id": id, "title": "Bank", "body": "code 123456", "replyToken": uuid(8)})
		m.send(frame{"kind": "test"})
		m.until("tests", 1.0)
		log, _ := os.ReadFile(filepath.Join(m.dir, "notices.txt"))
		for _, want := range []string{
			"|File received from Galaxy|Saved on your Mac. Click to show in Finder.|\n", "|Document from Galaxy|",
			"|Continue from your Galaxy|", id + "|Chat|Lunch?|local.galaxylink.synced-message\n", id + "|Bank|New notification|\n",
		} {
			if !strings.Contains(string(log), want) {
				t.Errorf("missing %q in\n%s", want, log)
			}
		}
	})
	t.Run("photos", func(t *testing.T) {
		m.t = t
		m.do("act 601")
		ask := m.expect("photoRequest")
		if ask["action"] != "recent" {
			t.Fatal(ask)
		}
		for i := range 3 {
			m.send(frame{"kind": "photoThumb", "id": ask["id"], "token": uuid(20 + i), "data": jpg(160, 120)})
		}
		m.send(frame{"kind": "photoResult", "id": ask["id"], "reason": "ready"})
		m.until("photoPending", false)
		m.do("panel camera")
		ask = m.expect("photoRequest")
		if ask["action"] != "camera" {
			t.Fatal(ask)
		}
		m.send(frame{"kind": "photoResult", "id": ask["id"], "reason": "sending"})
		shot, _ := base64.StdEncoding.DecodeString(jpg(800, 600))
		m.upload(ask["id"].(string), "20261228_040000.jpg", shot, false)
		m.until("photoPending", false)
		if got, _ := os.ReadFile(filepath.Join(m.dir, "downloads/Galaxy Link/20261228_040000.jpg")); !bytes.Equal(got, shot) {
			t.Fatal("photo differs")
		}
	})
	t.Run("webcam", func(t *testing.T) {
		m.t = t
		m.do("act 660")
		ask := m.expect("webcam")
		if ask["action"] != "start" {
			t.Fatal(ask)
		}
		m.send(frame{"kind": "webcamState", "id": ask["id"], "state": "live"})
		still := jpg(320, 240)
		for seq := 1; seq <= 30; seq++ {
			m.send(frame{"kind": "webcamFrame", "id": ask["id"], "seq": seq, "data": still})
			if f := m.expect("webcam"); f["action"] != "ack" || f["seq"] != float64(seq) {
				t.Fatal(f)
			}
		}
		m.until("webcamLive", true)
		m.do("act 661")
		if f := m.expect("webcam"); f["action"] != "stop" {
			t.Fatal(f)
		}
		m.until("webcamLive", false)
	})
	t.Run("menu and panel", func(t *testing.T) {
		m.t = t
		menu := m.seen("menu")
		for _, want := range []string{
			"Galaxy Link|Connected over Wi-Fi  ·  71% battery|", "|Bluetooth Calls[", "|Send Files to Galaxy…|", "|Web Handoff[",
			"|Camera & Photos[", "Galaxy Hotspot[", "|Automations[", "|Connection[Bluetooth Fallback|Mobile Data Fallback||Pair a New Phone…|]|", "|Quit Galaxy Link|",
		} {
			if !strings.Contains(menu, want) {
				t.Errorf("missing %q in\n%s", want, menu)
			}
		}
		if strings.Contains(menu, "Web Handoff[]") {
			t.Error("the Web Handoff menu stayed empty")
		}
		if got := m.seen("click"); got != "true 352.0 true" {
			t.Fatal(got)
		}
		if got := m.seen("click"); !strings.HasPrefix(got, "false") {
			t.Fatal(got)
		}
	})
	t.Run("sleep and wake", func(t *testing.T) {
		m.t = t
		m.do("sleep")
		m.until("photosEnabled", false)
		m.say(modern)
		m.say(`{"kind":"test"}`)
		if s := m.until("tests", 2.0); s["photosEnabled"] != false || s["dropEnabled"] != true {
			t.Fatal(s)
		}
		m.do("wake")
		m.expect("probe")
		m.say(modern)
		m.until("photosEnabled", true)
	})
	t.Run("replacement ends the session", func(t *testing.T) {
		m.t = t
		m.send(frame{"kind": "dropStart", "id": uuid(9), "name": "cut.bin", "size": 9, "document": false})
		m.expect("dropAck")
		m.connect()
		m.expect("probe")
		m.until("v2", false)
		m.say(modern)
		s := m.until("v2", true)
		if s["dropReceiving"] != false {
			t.Fatal("the transfer outlived its connection")
		}
		m.upload(uuid(10), "after.txt", []byte("works"), false)
	})
	t.Run("quit", func(t *testing.T) {
		m.t = t
		m.do("act 9")
		done := make(chan error, 1)
		go func() { done <- m.cmd.Wait() }()
		select {
		case err := <-done:
			check(t, err)
		case <-time.After(5 * time.Second):
			t.Fatal("still running")
		}
		m.until("ready", false)
	})
}

func TestLegacyPhone(t *testing.T) {
	m := start(t)
	m.connect()
	m.greet(legacy)
	if s := m.until("battery", 64.0); s["continuity"] != false || s["v2"] != false || s["dropEnabled"] != false {
		t.Fatal(s)
	}
	m.board("still syncing")
	if f := m.expect("clip"); f["text"] != "still syncing" {
		t.Fatal(f)
	}
	m.say(`{"kind":"clip","text":"both ways"}`)
	m.expect("ack")
	m.send(frame{"kind": "dropStart", "id": uuid(1), "name": "a.txt", "size": 1, "document": false})
	id := base64.StdEncoding.EncodeToString(bytes.Repeat([]byte{7}, 32))
	m.send(frame{"kind": "notice", "id": id, "title": "Chat", "body": "Lunch?"})
	m.do("act 601\nact 660\nact 720")
	m.quiet(600 * time.Millisecond)
	log, _ := os.ReadFile(filepath.Join(m.dir, "notices.txt"))
	if string(log) != id+"|Chat|Lunch?|\n" {
		t.Fatalf("%q", log)
	}
	m.cmd.Process.Signal(os.Interrupt)
}
