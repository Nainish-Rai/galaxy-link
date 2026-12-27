package main

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"strings"
	"testing"
)

const (
	id       = "114a69c9-4181-42be-981c-f359c1cbe73b"
	token    = "00000000-0000-4000-8000-000000000002"
	noticeID = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
	clock    = 1797624828812
)

func TestContinuityFrames(t *testing.T) {
	const maxSize = 268435456
	good := []struct {
		name      string
		direction string
		fields    map[string]any
	}{
		{"dropStart", "both", map[string]any{"name": "résumé.txt", "size": 0, "document": false}},
		{"dropStart", "both", map[string]any{"name": strings.Repeat("😀", 50), "size": maxSize, "document": true}},
		{"dropChunk", "both", map[string]any{"offset": maxSize - 1, "data": "/w=="}},
		{"dropEnd", "both", map[string]any{"sha256": strings.Repeat("ba", 32)}},
		{"dropAck", "both", map[string]any{"offset": maxSize, "done": true}},
		{"dropCancel", "both", map[string]any{"reason": "timeout"}},
		{"handoff", "both", map[string]any{"url": "https://example.test/a?p=3&x=2#where", "at": clock}},
		{"handoffResult", "both", map[string]any{"ok": false}},
		{"reply", "phoneward", map[string]any{"token": token, "text": strings.Repeat("😀", 1024), "at": clock}},
		{"replyResult", "macward", map[string]any{"ok": true, "reason": "sent"}},
		{"replyRefresh", "macward", map[string]any{"token": token}},
		{"replyResult", "macward", map[string]any{"ok": false, "reason": "blocked"}},
		{"notice", "macward", map[string]any{"title": "Test", "body": "Hello", "replyToken": token}},
	}
	for _, tc := range good {
		t.Run(tc.name, func(t *testing.T) {
			m := tc.fields
			m["kind"] = tc.name
			m["id"] = id
			if tc.name == "notice" {
				m["id"] = noticeID
			}
			valid := func(m map[string]any) []byte {
				t.Helper()
				wire, err := json.Marshal(m)
				if err != nil {
					t.Fatal(err)
				}
				return wire
			}
			for _, fromPhone := range []bool{true, false} {
				ok := tc.direction == "both" || (fromPhone == (tc.direction == "macward"))
				kind, data := frame(valid(m), fromPhone)
				if !ok {
					if kind != "" || data != nil {
						t.Error("wrong direction accepted")
					}
					continue
				}
				if kind != tc.name || len(data) == 0 || data[len(data)-1] != '\n' {
					t.Fatal("valid frame dropped")
				}
				reject := func(wire []byte, desc string) {
					t.Helper()
					if _, out := frame(wire, fromPhone); out != nil {
						t.Error("accepted " + desc)
					}
				}
				reject(append([]byte(`{"i\u0064":"ignored",`), valid(m)[1:]...), "escaped duplicate field")
				reject(append([]byte(`{"unknown":1,`), valid(m)[1:]...), "extra field")
				for key, value := range m {
					delete(m, key)
					if key != "replyToken" { // no-token alerts retain the legacy wire format
						reject(valid(m), "missing "+key)
					}
					m[key] = nil
					reject(valid(m), "null "+key)
					m[key] = value
				}
			}
		})
	}
}

func TestCapabilities(t *testing.T) {
	for _, tc := range []struct {
		phone bool
		kind  string
		wire  string
	}{
		{true, "status", `{"kind":"status","alerts":true,"auto":false,"battery":80}`},
		{true, "status", `{"kind":"status","continuity":true,"drop":true,"replies":true,"handoff":false}`},
		{false, "probe", `{"kind":"probe","imageTest":false,"continuity":true}`},
	} {
		if kind, _ := frame([]byte(tc.wire), tc.phone); kind != tc.kind {
			t.Error("rejected capability negotiation")
		}
		if _, data := frame([]byte(tc.wire), !tc.phone); data != nil {
			t.Error("accepted reversed capability negotiation")
		}
	}
}

func TestContinuityMalformed(t *testing.T) {
	const invalidReply = `{"kind":"reply","id":"` + id + `","token":"` + token + `","at":1,"text":`
	start := func(name string, size string) string {
		return fmt.Sprintf(`{"kind":"dropStart","id":"%s","document":true,"size":%s,"name":%q}`, id, size, name)
	}
	chunk := func(data string, offset int) string {
		return fmt.Sprintf(`{"kind":"dropChunk","id":"%s","offset":%d,"data":%q}`, id, offset, data)
	}
	invalid := []string{
		start("ok", "-1"), start("ok", "268435457"), start("ok", "0.0"), start("ok", `"5"`),
		chunk("", 0), chunk("AA", 0), chunk("AA==", -1), chunk("AA==", 268435456),
		chunk("AAA=", 268435455), chunk("AB==", 0), chunk("AA==\n", 0), chunk("_w==", 0),
		chunk(base64.StdEncoding.EncodeToString(make([]byte, 32769)), 0),
		`{"kind":"dropAck","id":"` + id + `","offset":0,"done":"true"}`,
		`{"kind":"dropAck","id":"` + strings.ToUpper(id) + `","offset":0,"done":true}`,
		`{"kind":"dropAck","id":"` + id + `","offset":268435457,"done":false}`,
		`{"kind":"dropEnd","id":"` + id + `","sha256":"` + strings.Repeat("A", 64) + `"}`,
		`{"kind":"dropEnd","id":"` + id + `","sha256":"` + strings.Repeat("a", 63) + `"}`,
		`{"kind":"dropCancel","id":"` + id + `","reason":"other"}`,
		`{"kind":"handoffResult","id":"` + id + `","ok":1}`,
		`{"kind":"handoff","id":"` + id + `","url":"https://example.test","at":"1"}`,
		invalidReply + `"\u200B"}`, invalidReply + `"Hello\u0000"}`,
		invalidReply + `"  \n  "}`, invalidReply + `"` + strings.Repeat("a", 4097) + `"}`,
		strings.Replace(invalidReply, token, id[:6], 1) + `"text"}`,
		strings.Replace(invalidReply, `"at":1`, `"at":0`, 1) + `"text"}`,
		strings.Replace(invalidReply, `"at":1`, `"at":1e5`, 1) + `"text"}`,
		`{"kind":"replyResult","id":"` + id + `","ok":false,"reason":"sent"}`,
		`{"kind":"replyResult","id":"` + id + `","ok":false,"reason":"no"}`,
		`{"kind":"replyResult","id":"` + id + `","ok":true,"reason":"blocked"}`,
		`{"kind":"notice","id":"` + noticeID + `","title":"Test","body":"Hello","replyToken":"invalid"}`,
		`{"kind":"status","replies":"false"}`, `{"kind":"status","drop":1}`,
		`{"kind":"status","handoff":null}`, `{"kind":"probe","continuity":1}`,
		`{"kind":"status","continuity":"yes"}`, `{"kind":"probe","drop":true}`,
		`{"kind":"probe","continuity":false,"continuity":true}`,
		`{"kind":"status","continuity":true,"cont\u0069nuity":false}`,
	}
	for _, name := range []string{"", " ", ".", "..", "../Document", "ab/c", "ab\\c", "a:b", ".hidden", "back.", "leading ", " leading", "a\nb", "foo\u202Etxt", strings.Repeat("😀", 51)} {
		invalid = append(invalid, start(name, "15"))
	}
	for _, address := range []string{"https:", "https://", "//example", "file:///tmp/test", "javascript:alert(1)", "https://:22/", "https://example.test:/", "https://example.test:65536/", "https://example.test:0/", "https://other@example.test", "https://example.test/a b", "https://example.test/\\app", "https://example.test/" + strings.Repeat("x", 4096)} {
		invalid = append(invalid, fmt.Sprintf(`{"kind":"handoff","id":"%s","url":%q,"at":%d}`, id, address, clock))
	}
	for i, wire := range invalid {
		for _, fromPhone := range []bool{true, false} {
			if _, data := frame([]byte(wire), fromPhone); data != nil {
				t.Errorf("accepted invalid case %d fromPhone=%t", i, fromPhone)
			}
		}
	}
}

func dropTestChunk(size int) string {
	// Android can escape every slash, including all slashes from these bytes.
	encoded := base64.StdEncoding.EncodeToString(bytes.Repeat([]byte{0xff}, size))
	return fmt.Sprintf(`{"data":"%s","id":"%s","kind":"dropChunk","offset":0}`, strings.ReplaceAll(encoded, "/", `\/`), id)
}

func TestEscapedAndroidChunk(t *testing.T) {
	line := dropTestChunk(32768)
	if len(line) < 65536 || len(line) >= maxLine {
		t.Fatal("wrong chunk fixture")
	}
	for _, fromPhone := range []bool{true, false} {
		kind, data := frame([]byte(line), fromPhone)
		var got struct{ Data []byte }
		if kind != "dropChunk" || json.Unmarshal(data, &got) != nil || !bytes.Equal(got.Data, bytes.Repeat([]byte{0xff}, 32768)) {
			t.Error("maximum Android-escaped payload lost")
		}
	}
}
