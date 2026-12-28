package protocolclient

import (
	"bytes"
	"encoding/json"
	"os"
	"testing"
)

func TestChatVectors(t *testing.T) {
	raw, err := os.ReadFile("../../docs/protocols/v1/vectors/chat.json")
	if err != nil {
		t.Fatal(err)
	}
	var v struct {
		Version int `json:"version"`
		Box     struct {
			Alice Identity `json:"alice"`
			Bob   Identity `json:"bob"`
			Code  string   `json:"code"`
		} `json:"box"`
		Attachment struct {
			GCMVector
			Plaintext []byte `json:"plaintext"`
		} `json:"attachment"`
		Backup struct {
			GCMVector
			Format   int             `json:"format"`
			Contents json.RawMessage `json:"contents"`
		} `json:"backup"`
	}
	if err := json.Unmarshal(raw, &v); err != nil {
		t.Fatal(err)
	}
	if v.Version != 1 || v.Backup.Format != 2 {
		t.Fatal("expected v1 vectors with a format 2 snapshot")
	}

	t.Run("identity", func(t *testing.T) {
		a, b := v.Box.Alice, v.Box.Bob
		for _, pair := range [][2]Identity{{a, b}, {b, a}} {
			code, err := ComparisonCode(pair[0], pair[1])
			if err != nil || code != v.Box.Code {
				t.Fatal("identity comparison code differs")
			}
		}
	})
	t.Run("attachment", func(t *testing.T) {
		data, err := v.Attachment.Open()
		if err != nil || !bytes.Equal(data, v.Attachment.Plaintext) {
			t.Fatal("attachment bytes differ")
		}
	})
	t.Run("snapshot", func(t *testing.T) {
		var want bytes.Buffer
		if err := json.Compact(&want, v.Backup.Contents); err != nil {
			t.Fatal(err)
		}
		data, err := v.Backup.Open()
		if err != nil || !bytes.Equal(data, want.Bytes()) {
			t.Fatal("snapshot JSON differs")
		}
	})
}
