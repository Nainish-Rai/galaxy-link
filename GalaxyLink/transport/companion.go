package main

import (
	"bytes"
	"encoding/json"
	"image/jpeg"
	"math"
	"regexp"
)

var pairingAddress = regexp.MustCompile(`(?i)^([0-9a-f]{2}:){5}[0-9a-f]{2}$`)

// Capabilities remain optional for older releases. The Mac advertises a
// protocol version. Only the Galaxy may report per-feature permissions.
func (m fields) validProbe() bool {
	for key, value := range m {
		switch key {
		case "kind":
		case "continuity", "v2", "imageTest":
			if !m.flag(key) {
				return false
			}
		case "pairingAddress":
			addr, ok := value.(string)
			if !ok || (addr != "" && !pairingAddress.MatchString(addr)) {
				return false
			}
		default:
			return false
		}
	}
	return m != nil
}

func (m fields) validStatus() bool {
	for key, value := range m {
		switch key {
		case "kind":
		case "alerts", "auto", "previews", "clipboard", "continuity", "drop", "replies", "handoff",
			"v2", "photos", "webcam", "hotspot", "dismiss":
			if !m.flag(key) {
				return false
			}
		case "battery":
			// BatteryManager reports Integer.MIN_VALUE if unavailable.
			n, ok := value.(json.Number)
			level, err := n.Int64()
			if !ok || err != nil || (level != -1<<31 && (level < -1 || level > 100)) {
				return false
			}
		default:
			return false
		}
	}
	return m != nil
}

// Reply and dismissal are independent actions, each bound by the phone to
// the same posting. Family can also be sent alone for adaptive suppression.
func (m fields) validNotice() bool {
	title, hasTitle := m["title"].(string)
	body, hasBody := m["body"].(string)
	if !hasTitle || !hasBody || len(title) > 4096 || len(body) > 4096 ||
		len(decodeBinary(m.text("id"), 32)) != 32 {
		return false
	}
	for key := range m {
		switch key {
		case "kind", "title", "body", "id":
		case "replyToken", "dismissToken":
			if !m.uuid(key) {
				return false
			}
		case "family":
			switch m.text(key) {
			case "whatsapp", "slack", "gmail":
			default:
				return false
			}
		default:
			return false
		}
	}
	return true
}

func webcamMessage(kind string) bool {
	return kind == "webcam" || kind == "webcamFrame" || kind == "webcamState"
}

// Android uses a signed Java int for both frame and ACK sequence numbers.
func (m fields) validWebcamSequence() bool {
	seq := m.number("seq")
	return seq > 0 && seq <= math.MaxInt32
}

// Check the compressed length and JPEG header without expanding the pixel
// buffer. The receiver is responsible for image dimensions and decoding.
func validJPEG(data string, limit int) bool {
	raw := decodeBinary(data, limit)
	if !bytes.HasSuffix(raw, []byte{0xff, 0xd9}) {
		return false
	}
	_, err := jpeg.DecodeConfig(bytes.NewReader(raw))
	return err == nil
}

// validContinuity has already checked the canonical UUID. The paired endpoints
// check freshness, the live request/session, and the number of thumbnails.
func (m fields) validCompanion(fromPhone bool) bool {
	switch m.text("kind") {
	case "photoRequest":
		if fromPhone || len(m) != 5 || m.number("at") <= 0 {
			return false
		}
		switch m.text("action") {
		case "camera", "recent":
			return m["token"] == ""
		case "download":
			return m.uuid("token")
		}
	case "photoThumb":
		return fromPhone && len(m) == 4 && m.uuid("token") && validJPEG(m.text("data"), 24<<10)
	case "photoResult":
		switch m.text("reason") {
		case "ready", "sending", "busy", "denied", "expired", "unavailable", "canceled", "empty", "failed":
			return fromPhone && len(m) == 3
		}
	case "webcam":
		if fromPhone || len(m) != 5 || m.number("at") <= 0 {
			return false
		}
		switch m.text("action") {
		case "start", "stop":
			return m.number("seq") == 0
		case "ack":
			return m.validWebcamSequence()
		}
	case "webcamState":
		switch m.text("state") {
		case "waiting", "live", "denied", "stopped", "busy", "failed", "expired":
			return fromPhone && len(m) == 3
		}
	case "webcamFrame":
		return fromPhone && len(m) == 4 && m.validWebcamSequence() && validJPEG(m.text("data"), 64<<10)
	case "hotspot":
		return !fromPhone && len(m) == 3 && m.number("at") > 0
	case "hotspotResult":
		switch m.text("reason") {
		case "ready", "waiting", "opened", "denied", "failed", "expired", "busy", "unavailable":
			return fromPhone && len(m) == 3
		}
	case "dismiss":
		return !fromPhone && len(m) == 4 && m.uuid("token") && m.number("at") > 0
	case "dismissResult":
		return fromPhone && len(m) == 3 && m.flag("ok")
	}
	return false
}
