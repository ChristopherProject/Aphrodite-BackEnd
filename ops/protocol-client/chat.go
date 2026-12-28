package protocolclient

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
)

type Identity struct {
	ID        string `json:"id"`
	PublicKey string `json:"publicKey"`
}

// ComparisonCode orders the two public identities by their ASCII account IDs.
func ComparisonCode(first, second Identity) (string, error) {
	if first.ID > second.ID {
		first, second = second, first
	}
	data, err := json.Marshal([]any{
		"Aphrodite box1",
		[2]string{first.ID, first.PublicKey},
		[2]string{second.ID, second.PublicKey},
	})
	if err != nil {
		return "", err
	}
	return fmt.Sprintf("%X", sha256.Sum256(data)), nil
}

// GCMVector combines the fixture key with the attachment or snapshot record.
// The JSON decoder reads the three byte slices as standard Base64.
type GCMVector struct {
	Key        []byte `json:"key"`
	IV         []byte `json:"iv"`
	Ciphertext []byte `json:"ciphertext"`
}

func (v GCMVector) Open() ([]byte, error) {
	if len(v.Key) != 32 || len(v.IV) != 12 {
		return nil, errors.New("expected a 32-byte key and 12-byte IV")
	}
	block, err := aes.NewCipher(v.Key)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	return gcm.Open(nil, v.IV, v.Ciphertext, nil)
}
