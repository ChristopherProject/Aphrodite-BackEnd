// From the repository root, run go test ops/protocol-client/*.go
package protocolclient

import (
	"encoding/json"
	"os"
	"reflect"
	"strconv"
	"strings"
	"testing"
)

type step struct {
	Kind   string            `json:"kind"`
	Method string            `json:"method"`
	URL    string            `json:"url"`
	Body   string            `json:"body"`
	Auth   map[string]string `json:"auth"`
}

func TestSigningVectors(t *testing.T) {
	raw, err := os.ReadFile("../../docs/protocols/v1/vectors/signing.json")
	if err != nil {
		t.Fatal(err)
	}
	var vectors struct {
		Version  int `json:"version"`
		Sessions []struct {
			Bootstrap Bootstrap `json:"bootstrap"`
			Steps     []step    `json:"steps"`
		} `json:"sessions"`
	}
	if err := json.Unmarshal(raw, &vectors); err != nil {
		t.Fatal(err)
	}
	if vectors.Version != 1 || len(vectors.Sessions) < 2 {
		t.Fatal("expected v1 vectors covering re-bootstrap")
	}

	// Reuse the client to exercise replacement of both counters.
	var client Client
	for i, session := range vectors.Sessions {
		if err := client.Init(session.Bootstrap); err != nil {
			t.Fatalf("session %d: %v", i, err)
		}
		var http, signal int
		for j, s := range session.Steps {
			seconds, err := strconv.ParseInt(s.Auth["timestamp"], 10, 64)
			if err != nil {
				t.Fatalf("session %d step %d: %v", i, j, err)
			}
			stamp := Stamp{Seconds: seconds, Nonce: s.Auth["nonce"]}
			switch s.Kind {
			case "http":
				http++
				headers, err := client.HTTP(s.Method, s.URL, s.Body, stamp)
				if err != nil {
					t.Fatalf("session %d step %d: %v", i, j, err)
				}
				want := map[string]string{
					"X-Chain-Key-Id":    s.Auth["keyId"],
					"X-Chain-Index":     s.Auth["index"],
					"X-Chain-Timestamp": s.Auth["timestamp"],
					"X-Chain-Nonce":     s.Auth["nonce"],
					"X-Chain-Signature": s.Auth["signature"],
				}
				if !reflect.DeepEqual(headers, want) {
					t.Fatalf("session %d step %d: HTTP headers differ", i, j)
				}
			case "signal":
				signal++
				frame, err := client.Signal(s.Body, stamp)
				if err != nil {
					t.Fatalf("session %d step %d: %v", i, j, err)
				}
				var signed struct {
					Auth map[string]string `json:"_auth"`
				}
				if err := json.Unmarshal([]byte(frame), &signed); err != nil {
					t.Fatalf("session %d step %d: %v", i, j, err)
				}
				prefix := strings.TrimSuffix(s.Body, "}") + `,"_auth":`
				if !strings.HasPrefix(frame, prefix) || !reflect.DeepEqual(signed.Auth, s.Auth) {
					t.Fatalf("session %d step %d: signaling envelope differs", i, j)
				}
			default:
				t.Fatalf("session %d step %d: unknown kind %q", i, j, s.Kind)
			}
		}
		if http == 0 || signal == 0 {
			t.Fatalf("session %d: expected both sequences", i)
		}
	}
}
