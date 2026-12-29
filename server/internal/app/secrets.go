package app

import (
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base32"
	"encoding/base64"
	"encoding/hex"
	"strings"
)

// Secrets have two parts: a public id used to find the row and a secret part
// of which only the SHA-256 is stored and compared in constant time.
// Both are long random values, so a slow password hash is not needed.

const (
	tokenPrefix = "ct1_"
	codeIDLen   = 8
	codeLen     = 32 // 160 random bits
)

func randomBytes(n int) []byte {
	b := make([]byte, n)
	rand.Read(b) // never fails since Go 1.24
	return b
}

func randomHex(n int) string { return hex.EncodeToString(randomBytes(n)) }

func hashSecret(s string) []byte {
	h := sha256.Sum256([]byte(s))
	return h[:]
}

func secretMatches(stored []byte, candidate string) bool {
	return subtle.ConstantTimeCompare(stored, hashSecret(candidate)) == 1
}

func newToken() (token, id string, hash []byte) {
	id = randomHex(8)
	secret := base64.RawURLEncoding.EncodeToString(randomBytes(32))
	return tokenPrefix + id + "_" + secret, id, hashSecret(secret)
}

func splitToken(token string) (id, secret string, ok bool) {
	rest, found := strings.CutPrefix(token, tokenPrefix)
	if !found || len(token) > 100 {
		return "", "", false
	}
	id, secret, ok = strings.Cut(rest, "_")
	return id, secret, ok && len(id) == 16 && secret != ""
}

func newCode() (code, id string, hash []byte) {
	code = base32.StdEncoding.WithPadding(base32.NoPadding).EncodeToString(randomBytes(20))
	return code, code[:codeIDLen], hashSecret(code[codeIDLen:])
}

// splitCode tolerates the grouping dashes, spaces and lowercase of a typed code.
func splitCode(code string) (id, secret string, ok bool) {
	if len(code) > 80 {
		return "", "", false
	}
	code = strings.ToUpper(strings.NewReplacer("-", "", " ", "").Replace(code))
	if len(code) != codeLen {
		return "", "", false
	}
	return code[:codeIDLen], code[codeIDLen:], true
}

func groupCode(code string) string {
	var parts []string
	for len(code) > 4 {
		parts, code = append(parts, code[:4]), code[4:]
	}
	return strings.Join(append(parts, code), "-")
}
