package main

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"unicode"
)

const (
	maxDropSize  = 256 << 20
	maxDropChunk = 32 << 10
	maxBLEChunk  = 4 << 10
)

var digestPattern = regexp.MustCompile(`^[0-9a-f]{64}$`)

// Control and continuity messages have flat, exact schemas. Reading the keys
// as tokens catches duplicate keys, including escaped spellings, before they
// could be collapsed into a map. The enclosing frame has checked JSON syntax.
type fields map[string]any

func strictFields(line []byte) fields {
	d := json.NewDecoder(bytes.NewReader(line))
	d.UseNumber()
	if start, err := d.Token(); err != nil || start != json.Delim('{') {
		return nil
	}
	m := make(fields)
	for d.More() {
		token, err := d.Token()
		key, ok := token.(string)
		if !ok || err != nil || m[key] != nil {
			return nil
		}
		val, err := d.Token()
		if err != nil || val == nil {
			return nil
		}
		switch val.(type) {
		case string, bool, json.Number:
			m[key] = val
		default:
			return nil
		}
	}
	return m
}

func (m fields) text(key string) string {
	v, _ := m[key].(string)
	return v
}

// Valid sizes, offsets and timestamps are nonnegative integers.
func (m fields) number(key string) int64 {
	n, ok := m[key].(json.Number)
	if !ok {
		return -1
	}
	v, err := n.Int64()
	if err != nil {
		return -1
	}
	return v
}

func (m fields) flag(key string) bool {
	_, ok := m[key].(bool)
	return ok
}

func (m fields) capabilities(keys ...string) bool {
	if m == nil {
		return false
	}
	for _, key := range keys {
		if m[key] != nil && !m.flag(key) {
			return false
		}
	}
	return true
}

// Existing control frames support mixed-case UUIDs. Continuity always uses
// lowercase UUIDs so matching a request and its response is unambiguous.
func (m fields) uuid(key string) bool {
	s := m.text(key)
	return controlID.MatchString(s) && s == strings.ToLower(s)
}

func (m fields) validControl() bool {
	if len(m) != 5 || m.number("at") <= 0 || !controlID.MatchString(m.text("id")) || !controlID.MatchString(m.text("target")) {
		return false
	}
	switch m.text("action") {
	case "mediaPlay", "mediaPause", "mediaNext", "mediaPrevious", "ring", "stopRing", "answer", "decline", "hangup":
		return true
	}
	return false
}

func (m fields) validNotice() bool {
	// Plain alerts retain their existing format. An actionable alert binds
	// one reply token to one Android notification digest.
	_, title := m["title"].(string)
	_, body := m["body"].(string)
	return len(m) == 5 && title && body && m.uuid("replyToken") && binarySize(m.text("id"), 32) == 32
}

// Strict() rejects nonzero padding bits, but still permits line breaks.
func binarySize(data string, limit int) int {
	if len(data) == 0 || len(data) > base64.StdEncoding.EncodedLen(limit) || strings.ContainsAny(data, "\r\n") {
		return 0
	}
	raw, err := base64.StdEncoding.Strict().DecodeString(data)
	if err != nil || len(raw) > limit {
		return 0
	}
	return len(raw)
}

func unsafeChar(r rune) bool {
	return unicode.IsControl(r) || unicode.In(r, unicode.Cf, unicode.Zl, unicode.Zp)
}

func validName(name string) bool {
	return len(name) > 0 && len(name) <= 200 && strings.TrimSpace(name) == name &&
		!strings.HasPrefix(name, ".") && !strings.HasSuffix(name, ".") &&
		!strings.ContainsAny(name, "/\\:") && strings.IndexFunc(name, unsafeChar) < 0
}

func validWebURL(s string) bool {
	if len(s) > 4096 || strings.ContainsRune(s, '\\') || strings.IndexFunc(s, func(r rune) bool { return unsafeChar(r) || unicode.IsSpace(r) }) >= 0 {
		return false
	}
	u, err := url.Parse(s)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") ||
		u.Hostname() == "" || u.User != nil || strings.HasSuffix(u.Host, ":") {
		return false
	}
	if port := u.Port(); port != "" {
		n, err := strconv.ParseUint(port, 10, 16)
		return err == nil && n != 0
	}
	return true
}

func validReplyText(text string) bool {
	if len(text) > 4096 {
		return false
	}
	visible := false
	for _, r := range text {
		if unicode.IsControl(r) && r != '\t' && r != '\n' && r != '\r' {
			return false
		}
		if !unicode.IsSpace(r) && !unicode.Is(unicode.Cf, r) {
			visible = true
		}
	}
	return visible
}

// These are stateless wire checks. Paired endpoints own freshness, active
// transfer offsets and integrity, user consent and one-shot reply tokens.
func (m fields) validContinuity(fromPhone bool) bool {
	if !m.uuid("id") {
		return false
	}
	switch m.text("kind") {
	case "dropStart":
		size := m.number("size")
		return len(m) == 5 && validName(m.text("name")) && size >= 0 && size <= maxDropSize && m.flag("document")
	case "dropChunk":
		offset := m.number("offset")
		n := binarySize(m.text("data"), maxDropChunk)
		return len(m) == 4 && n > 0 && offset >= 0 && offset <= int64(maxDropSize-n)
	case "dropEnd":
		return len(m) == 3 && digestPattern.MatchString(m.text("sha256"))
	case "dropAck":
		offset := m.number("offset")
		return len(m) == 4 && offset >= 0 && offset <= maxDropSize && m.flag("done")
	case "dropCancel":
		switch m.text("reason") {
		case "canceled", "busy", "unavailable", "invalid", "tooLarge", "storage", "timeout", "changed":
			return len(m) == 3
		}
	case "handoff":
		return len(m) == 4 && m.number("at") > 0 && validWebURL(m.text("url"))
	case "handoffResult":
		return len(m) == 3 && m.flag("ok")
	case "reply":
		return !fromPhone && len(m) == 5 && m.uuid("token") && m.number("at") > 0 && validReplyText(m.text("text"))
	case "replyRefresh":
		return fromPhone && len(m) == 3 && m.uuid("token") && m.text("id") != m.text("token")
	case "replyResult":
		if !fromPhone || len(m) != 4 || !m.flag("ok") {
			return false
		}
		switch m.text("reason") {
		case "sent":
			return m["ok"] == true
		case "expired", "unavailable", "invalid", "blocked":
			return m["ok"] == false
		}
	}
	return false
}
