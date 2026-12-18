package main

import (
	"bytes"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"image"
	"image/jpeg"
	"strings"
	"testing"
)

// Pad a real one-pixel JPEG using a comment marker to check both sides of
// the decoded byte limits. No camera, photo library or image files involved.
func sampleJPEG(size int) []byte {
	var b bytes.Buffer
	if err := jpeg.Encode(&b, image.NewGray(image.Rect(0, 0, 1, 1)), nil); err != nil {
		panic(err)
	}
	if size == 0 {
		return b.Bytes()
	}
	comment := make([]byte, size-b.Len())
	comment[0], comment[1] = 0xff, 0xfe
	binary.BigEndian.PutUint16(comment[2:], uint16(len(comment)-2))
	return bytes.Join([][]byte{b.Bytes()[:2], comment, b.Bytes()[2:]}, nil)
}

func packet(t *testing.T, fields map[string]any) []byte {
	t.Helper()
	wire, err := json.Marshal(fields)
	if err != nil {
		t.Fatal(err)
	}
	return wire
}

func TestCompanionSchemas(t *testing.T) {
	thumbnail := sampleJPEG(24576)
	video := sampleJPEG(65536)
	for _, tc := range []struct {
		name      string
		fromPhone bool
		fields    map[string]any
	}{
		{"photoRequest", false, map[string]any{"action": "camera", "token": "", "at": clock}},
		{"photoRequest", false, map[string]any{"action": "recent", "token": "", "at": clock}},
		{"photoRequest", false, map[string]any{"action": "download", "token": token, "at": clock}},
		{"photoThumb", true, map[string]any{"token": token, "data": thumbnail}},
		{"photoResult", true, map[string]any{"reason": "ready"}},
		{"webcam", false, map[string]any{"action": "start", "seq": 0, "at": clock}},
		{"webcam", false, map[string]any{"action": "ack", "seq": 1, "at": clock}},
		{"webcam", false, map[string]any{"action": "stop", "seq": 0, "at": clock}},
		{"webcamFrame", true, map[string]any{"seq": 1, "data": video}},
		{"webcamState", true, map[string]any{"state": "live"}},
		{"hotspot", false, map[string]any{"at": clock}},
		{"hotspotResult", true, map[string]any{"reason": "waiting"}},
		{"dismiss", false, map[string]any{"at": clock, "token": token}},
		{"dismissRefresh", true, map[string]any{"token": token}},
		{"dismissResult", true, map[string]any{"ok": true}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			m := tc.fields
			m["kind"], m["id"] = tc.name, id
			wire := packet(t, m)
			kind, normalized := frame(wire, tc.fromPhone)
			if kind != tc.name || !bytes.Equal(normalized, append(wire, '\n')) {
				t.Fatal("valid frame lost or altered")
			}
			if _, data := frame(wire, !tc.fromPhone); data != nil {
				t.Fatal("accepted reversed frame")
			}
			reject := func(in []byte, why string) {
				t.Helper()
				if _, data := frame(in, tc.fromPhone); data != nil {
					t.Errorf("accepted %s", why)
				}
			}
			reject(append([]byte(`{"i\u0064":"first",`), wire[1:]...), "escaped duplicate")
			reject(append([]byte(`{"other":42,`), wire[1:]...), "extra field")
			for k, v := range m {
				delete(m, k)
				reject(packet(t, m), "missing "+k)
				m[k] = nil
				reject(packet(t, m), "null "+k)
				m[k] = v
			}
			m["id"] = strings.ToUpper(id)
			reject(packet(t, m), "noncanonical UUID")
		})
	}
}

func TestCompanionReject(t *testing.T) {
	jpegText := base64.StdEncoding.EncodeToString(sampleJPEG(0))
	for i, m := range []map[string]any{
		{"kind": "photoRequest", "action": "camera", "token": token, "at": clock},
		{"kind": "photoRequest", "action": "capture", "token": "", "at": clock},
		{"kind": "photoRequest", "action": "recent", "token": false, "at": clock},
		{"kind": "photoRequest", "action": "download", "token": "", "at": clock},
		{"kind": "photoThumb", "data": sampleJPEG(24577), "token": token},
		{"kind": "photoThumb", "data": jpegText, "token": strings.ToUpper(id)},
		{"kind": "photoThumb", "data": jpegText + "\n", "token": token},
		{"kind": "photoResult", "reason": "opened"},
		{"kind": "webcam", "action": "ack", "seq": 0, "at": clock},
		{"kind": "webcam", "action": "ack", "seq": int64(1) << 31, "at": clock},
		{"kind": "webcam", "action": "start", "seq": 1, "at": clock},
		{"kind": "webcam", "action": "start", "seq": "0", "at": clock},
		{"kind": "webcam", "action": "record", "seq": 0, "at": clock},
		{"kind": "webcam", "action": "stop", "seq": 0, "at": -1},
		{"kind": "webcamFrame", "seq": -1, "data": jpegText},
		{"kind": "webcamFrame", "seq": 0, "data": jpegText},
		{"kind": "webcamFrame", "seq": 1.5, "data": jpegText},
		{"kind": "webcamFrame", "seq": int64(1) << 31, "data": jpegText},
		{"kind": "webcamFrame", "seq": 1, "data": sampleJPEG(65537)},
		{"kind": "webcamFrame", "seq": 1, "data": sampleJPEG(2048)[:2046]},
		{"kind": "webcamFrame", "seq": 1, "data": ""},
		{"kind": "webcamFrame", "seq": 1, "data": []byte("not jpeg")},
		{"kind": "webcamState", "state": "ready"},
		{"kind": "hotspot", "at": "1"},
		{"kind": "hotspot", "at": 0},
		{"kind": "hotspotResult", "reason": "live"},
		{"kind": "dismiss", "at": clock, "token": "!"},
		{"kind": "dismiss", "at": false, "token": token},
		{"kind": "dismissResult", "ok": 1},
		{"kind": "dismissRefresh", "token": id},
	} {
		m["id"] = id
		for _, phone := range []bool{true, false} {
			if _, out := frame(packet(t, m), phone); out != nil {
				t.Errorf("accepted case %d fromPhone=%t", i, phone)
			}
		}
	}
}

func TestCompanionNegotiation(t *testing.T) {
	for _, tc := range []struct {
		phone bool
		wire  string
		valid bool
	}{
		{false, `{"kind":"probe","continuity":true,"pairingAddress":"","v2":true}`, true},
		{false, `{"kind":"probe","pairingAddress":"00:00:00:AB:AB:AB","imageTest":true,"continuity":true,"v2":true}`, true},
		{true, `{"kind":"status","battery":-2147483648,"clipboard":true,"alerts":true,"auto":true,"previews":true,"drop":true,"replies":true,"handoff":true,"continuity":true,"v2":true,"webcam":true,"hotspot":true,"photos":true,"dismiss":true}`, true},
		{false, `{"kind":"probe","v2":"true"}`, false},
		{false, `{"kind":"probe","v2":true,"v\u0032":false}`, false},
		{false, `{"kind":"probe","pairingAddress":"not-a-mac"}`, false},
		{false, `{"kind":"probe","imageTest":1}`, false},
		{true, `{"kind":"status","v2":"true"}`, false},
		{true, `{"kind":"status","webcam":false,"web\u0063am":true}`, false},
		{true, `{"kind":"status","pairingAddress":""}`, false},
		{true, `{"kind":"status","photos":true,"unexpected":true}`, false},
	} {
		if _, data := frame([]byte(tc.wire), tc.phone); (data != nil) != tc.valid {
			t.Errorf("valid=%t for %s", tc.valid, tc.wire)
		}
	}
	for _, feature := range []string{"photos", "webcam", "hotspot", "dismiss"} {
		for _, m := range []map[string]any{
			{"kind": "probe", feature: true},
			{"kind": "status", feature: 1},
		} {
			if _, data := frame(packet(t, m), m["kind"] == "status"); data != nil {
				t.Errorf("accepted invalid capability %s", feature)
			}
		}
	}
}

func TestCompanionNotice(t *testing.T) {
	for _, family := range []string{"", "gmail", "slack", "whatsapp"} {
		for mask := 0; mask < 4; mask++ {
			m := map[string]any{"kind": "notice", "id": noticeID, "title": "Synthetic", "body": "Example"}
			if family != "" {
				m["family"] = family
			}
			if mask&1 != 0 {
				m["replyToken"] = token
			}
			if mask&2 != 0 {
				m["dismissToken"] = id
			}
			wire := packet(t, m)
			if kind, data := frame(wire, true); kind != "notice" || !bytes.Equal(data, append(wire, '\n')) {
				t.Fatalf("lost notice family=%q mask=%d", family, mask)
			}
			if _, data := frame(wire, false); data != nil {
				t.Fatal("reversed notice accepted")
			}
		}
	}
	for key, bad := range map[string]any{
		"family": "mail", "replyToken": nil, "dismissToken": "no", "id": "unknown", "title": false, "body": []string{"secret"}, "extra": true,
	} {
		m := map[string]any{"kind": "notice", "id": noticeID, "title": "Test", "body": "Synthetic", "family": "gmail", "dismissToken": token}
		m[key] = bad
		if _, out := frame(packet(t, m), true); out != nil {
			t.Errorf("accepted invalid notice %s", key)
		}
	}
}
