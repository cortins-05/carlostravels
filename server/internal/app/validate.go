package app

import (
	"regexp"
	"strings"
	"unicode"
	"unicode/utf8"
)

var (
	uuidPattern = regexp.MustCompile(`^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`)
	extPattern  = regexp.MustCompile(`^[a-z0-9]{1,8}$`)
	hashPattern = regexp.MustCompile(`^[0-9a-f]{64}$`)
)

func isUUID(s string) bool { return uuidPattern.MatchString(s) }

// validName applies the rule the apps use for family names (docs/vectores/README.md).
func validName(s string) bool {
	if !utf8.ValidString(s) {
		return false
	}
	n := utf8.RuneCountInString(s)
	if n < 1 || n > 40 {
		return false
	}
	onlySpaces := true
	for _, r := range s {
		if unicode.IsControl(r) || unicode.Is(unicode.Bidi_Control, r) || r == '\u2028' || r == '\u2029' {
			return false
		}
		if !unicode.Is(unicode.Zs, r) {
			onlySpaces = false
		}
	}
	return !onlySpaces
}

const (
	webInviteBase = "https://cortins-05.github.io/carlostravels/unirse/#"
	appInviteBase = "carlostravels://unirse?"
)

// encodeParam escapes everything except A-Z a-z 0-9 - . _ ~ with uppercase hex.
func encodeParam(s string) string {
	const hexDigits = "0123456789ABCDEF"
	var b strings.Builder
	for i := 0; i < len(s); i++ {
		c := s[i]
		if c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || strings.IndexByte("-._~", c) >= 0 {
			b.WriteByte(c)
			continue
		}
		b.Write([]byte{'%', hexDigits[c>>4], hexDigits[c&15]})
	}
	return b.String()
}

// inviteLinks builds the version 2 invitation: the web link (shared and shown as QR) and the app link.
// The secret travels in the fragment of the web link, which browsers never send.
func inviteLinks(familyID, familyName, serverURL, code string) (web, app string) {
	q := "v=2&f=" + familyID + "&n=" + encodeParam(familyName) + "&s=" + encodeParam(serverURL) + "&c=" + code
	return webInviteBase + q, appInviteBase + q
}
