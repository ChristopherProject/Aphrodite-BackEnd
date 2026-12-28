// Package protocolclient is an offline reference for Aphrodite signing vectors.
// Callers supply the fixture clock and nonce and process steps in order.
package protocolclient

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"net/url"
	"strconv"
	"strings"
)

type Bootstrap struct {
	KeyID string `json:"chainKeyId"`
	Key   string `json:"chainKey"`
	Index int64  `json:"chainIndex"`
}

type Stamp struct {
	Seconds int64
	Nonce   string
}

type chain struct {
	key   []byte
	index int64
	label string
}

type Client struct {
	keyID     string
	http      chain
	signaling chain
}

func mac(key []byte, text string) []byte {
	h := hmac.New(sha256.New, key)
	h.Write([]byte(text))
	return h.Sum(nil)
}

// Init replaces both sequences, including after a new bootstrap.
func (c *Client) Init(b Bootstrap) error {
	root, err := base64.StdEncoding.DecodeString(b.Key)
	if err != nil || len(root) != 32 || b.KeyID == "" || b.Index < 0 {
		return errors.New("invalid fixture bootstrap")
	}
	c.keyID = b.KeyID
	c.http = chain{key: root, index: b.Index}
	c.signaling = chain{key: mac(root, "ws-bootstrap"), label: "ws-"}
	return nil
}

type auth struct {
	KeyID     string `json:"keyId"`
	Index     string `json:"index"`
	Timestamp string `json:"timestamp"`
	Nonce     string `json:"nonce"`
	Signature string `json:"signature"`
}

func (s *chain) sign(keyID, prefix, body string, stamp Stamp) auth {
	timestamp := strconv.FormatInt(stamp.Seconds, 10)
	text := strings.Join([]string{prefix, timestamp, stamp.Nonce, body}, "\n")
	key := mac(s.key, s.label+"message")
	result := auth{
		KeyID:     keyID,
		Index:     strconv.FormatInt(s.index, 10),
		Timestamp: timestamp,
		Nonce:     stamp.Nonce,
		Signature: hex.EncodeToString(mac(key, text)),
	}
	s.key = mac(s.key, s.label+"chain")
	s.index++
	return result
}

// HTTP returns the five headers for an already URL-encoded target and exact body.
func (c *Client) HTTP(method, target, body string, stamp Stamp) (map[string]string, error) {
	if c.keyID == "" {
		return nil, errors.New("initialize the client first")
	}
	u, err := url.Parse(target)
	if err != nil {
		return nil, err
	}
	u.ForceQuery = false // The browser drops a bare question mark.
	prefix := strings.ToUpper(method) + "\n" + u.RequestURI()
	a := c.http.sign(c.keyID, prefix, body, stamp)
	return map[string]string{
		"X-Chain-Key-Id":    a.KeyID,
		"X-Chain-Index":     a.Index,
		"X-Chain-Timestamp": a.Timestamp,
		"X-Chain-Nonce":     a.Nonce,
		"X-Chain-Signature": a.Signature,
	}, nil
}

// Signal preserves the exact field order and escaping of the compact JSON input.
func (c *Client) Signal(body string, stamp Stamp) (string, error) {
	if c.keyID == "" {
		return "", errors.New("initialize the client first")
	}
	var envelope struct {
		Type string `json:"type"`
		To   string `json:"to"`
	}
	if err := json.Unmarshal([]byte(body), &envelope); err != nil {
		return "", err
	}
	if envelope.Type == "" || envelope.To == "" || !strings.HasSuffix(body, "}") {
		return "", errors.New("expected a compact signaling envelope")
	}
	prefix := "WS\n" + envelope.Type + "\n" + envelope.To
	a := c.signaling.sign(c.keyID, prefix, body, stamp)
	encoded, err := json.Marshal(a)
	if err != nil {
		return "", err
	}
	return body[:len(body)-1] + `,"_auth":` + string(encoded) + "}", nil
}
