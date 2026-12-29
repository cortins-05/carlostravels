import Foundation

/// What a group is. It only changes words and icons; the raw values are those of the link.
public enum GroupKind: String, Sendable, Hashable, CaseIterable {
    case family, friends
}

/// The identity of a group of phones that share trips, as the shared format names it.
public struct Family: Sendable, Hashable {
    public var id: String
    public var name: String

    public init(id: String, name: String) {
        self.id = id
        self.name = name
    }
}

/// Why a link is not an accepted invitation. The raw values are those of `invitaciones.json`.
public enum InvitationError: String, Error, Sendable {
    case notInvitation = "not_invitation"
    case encoding
    case duplicate
    case version
    case familyId = "family_id"
    case name
    case server
    case code
}

/// Where the family's own server is and the single use code to join it.
public struct ServerInvitation: Sendable, Hashable {
    public var url: String
    public var code: String

    public init(url: String, code: String) {
        self.url = url
        self.code = code
    }
}

/// Everything a link says.
public struct Invite: Sendable, Hashable {
    public var family: Family
    public var kind: GroupKind
    public var server: ServerInvitation?
    public var drive: Bool
    /// The iOS OAuth client of the family's Google project, so that nobody types it twice.
    public var iosClientId: String?

    public init(
        family: Family, kind: GroupKind = .family, server: ServerInvitation? = nil, drive: Bool = false,
        iosClientId: String? = nil
    ) {
        self.family = family
        self.kind = kind
        self.server = server
        self.drive = drive
        self.iosClientId = iosClientId
    }
}

/// The link that the QR code carries. It says which family to join and grants no access:
/// everything in it is untrusted. The rules are written down in docs/vectores/README.md.
public enum Invitation {
    public static let webPrefix = "https://cortins-05.github.io/carlostravels/unirse/#"
    public static let appPrefix = "carlostravels://unirse?"
    public static let maxLinkLength = 2048
    public static let maxNameLength = 40

    public static func parse(_ link: String) throws(InvitationError) -> Family {
        try read(link).family
    }

    public static func read(_ link: String) throws(InvitationError) -> Invite {
        let trimmed = link.trimmingCharacters(in: CharacterSet(charactersIn: " \t\r\n"))
        // Bytes, not characters: "\r\n" or a combining mark must not hide inside a character.
        let bytes = Array(trimmed.utf8)
        guard bytes.count <= maxLinkLength, bytes.allSatisfy({ (0x21...0x7E).contains($0) }),
              let prefix = [webPrefix, appPrefix].first(where: { bytes.starts(with: $0.utf8) })
        else { throw .notInvitation }
        let query = bytes.dropFirst(prefix.utf8.count)
        guard !query.contains(UInt8(ascii: "#")) else { throw .notInvitation }

        var pairs: [(key: String, value: String)] = []
        for part in query.split(separator: UInt8(ascii: "&")) {
            let separator = part.firstIndex(of: UInt8(ascii: "="))
            let key = part[..<(separator ?? part.endIndex)]
            let value = separator.map { part[part.index(after: $0)...] } ?? []
            pairs.append((try decode(key), try decode(value)))
        }
        var values: [[UInt8]: String] = [:]
        for pair in pairs {
            // Keyed by bytes: String equality would treat composed and decomposed keys as equal.
            guard values.updateValue(pair.value, forKey: Array(pair.key.utf8)) == nil else { throw .duplicate }
        }

        let second = isExactly(values[Array("v".utf8)], "2")
        guard second || isExactly(values[Array("v".utf8)], "1") else { throw .version }
        guard let id = values[Array("f".utf8)], isUUID(id) else { throw .familyId }
        guard let name = values[Array("n".utf8)], isValidName(name) else { throw .name }
        var invite = Invite(family: Family(id: id.lowercased(), name: name))
        // Any other value is a family, so that a later app can add kinds.
        if isExactly(values[Array("k".utf8)], GroupKind.friends.rawValue) { invite.kind = .friends }
        if second {
            guard let server = values[Array("s".utf8)], ServerAddress.isCanonical(server) else { throw .server }
            guard let code = values[Array("c".utf8)], isPairingCode(code) else { throw .code }
            invite.server = ServerInvitation(url: server, code: code)
        } else if isExactly(values[Array("t".utf8)], "drive") {
            invite.drive = true
            // A malformed one is ignored: the family can still be joined.
            invite.iosClientId = values[Array("i".utf8)].flatMap { IOSClientID.isValid($0) ? $0 : nil }
        }
        return invite
    }

    private static func isPairingCode(_ text: String) -> Bool {
        text.utf8.count == 32 && text.utf8.allSatisfy { (0x41...0x5A).contains($0) || (0x32...0x37).contains($0) }
    }

    /// 1 to 40 code points, not only spaces, no control or direction-changing characters.
    public static func isValidName(_ name: String, maxLength: Int = maxNameLength) -> Bool {
        let scalars = name.unicodeScalars
        guard (1...maxLength).contains(scalars.count) else { return false }
        var visible = false
        for scalar in scalars {
            if scalar.properties.generalCategory == .control || scalar.properties.isBidiControl
                || scalar.value == 0x2028 || scalar.value == 0x2029 {
                return false
            }
            if scalar.properties.generalCategory != .spaceSeparator { visible = true }
        }
        return visible
    }

    public static func webLink(
        _ family: Family, kind: GroupKind = .family, server: ServerInvitation? = nil, drive: Bool = false,
        iosClientId: String? = nil
    ) -> String {
        webPrefix + query(Invite(
            family: family, kind: kind, server: server, drive: drive, iosClientId: iosClientId))
    }

    public static func appLink(
        _ family: Family, kind: GroupKind = .family, server: ServerInvitation? = nil, drive: Bool = false,
        iosClientId: String? = nil
    ) -> String {
        appPrefix + query(Invite(
            family: family, kind: kind, server: server, drive: drive, iosClientId: iosClientId))
    }

    private static func query(_ invite: Invite) -> String {
        var text = "v=\(invite.server == nil ? 1 : 2)&f=\(invite.family.id)&n=\(encode(invite.family.name))"
        if let server = invite.server {
            text += "&s=\(encode(server.url))&c=\(server.code)"
        } else if invite.drive {
            text += "&t=drive"
            if let id = invite.iosClientId { text += "&i=\(encode(id))" }
        }
        if invite.kind == .friends { text += "&k=friends" }
        return text
    }

    private static func encode(_ text: String) -> String {
        let unreserved = Set("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~".utf8)
        let hex = Array("0123456789ABCDEF".utf8)
        var result: [UInt8] = []
        for byte in text.utf8 {
            if unreserved.contains(byte) {
                result.append(byte)
            } else {
                result += [UInt8(ascii: "%"), hex[Int(byte >> 4)], hex[Int(byte & 0x0F)]]
            }
        }
        return String(decoding: result, as: UTF8.self)
    }

    private static func decode(_ text: ArraySlice<UInt8>) throws(InvitationError) -> String {
        var bytes: [UInt8] = []
        var rest = text[...]
        while let byte = rest.popFirst() {
            if byte != UInt8(ascii: "%") {
                bytes.append(byte)
                continue
            }
            guard let high = rest.popFirst().flatMap(hexValue), let low = rest.popFirst().flatMap(hexValue)
            else { throw .encoding }
            bytes.append(high << 4 | low)
        }
        // Repairing would change the bytes, so a difference means they were not UTF-8.
        let decoded = String(decoding: bytes, as: UTF8.self)
        guard decoded.utf8.elementsEqual(bytes) else { throw .encoding }
        return decoded
    }

    private static func hexValue(_ byte: UInt8) -> UInt8? {
        Character(UnicodeScalar(byte)).hexDigitValue.map(UInt8.init)
    }

    private static func isExactly(_ value: String?, _ expected: String) -> Bool {
        value.map { $0.utf8.elementsEqual(expected.utf8) } ?? false
    }

    private static func isUUID(_ text: String) -> Bool {
        let bytes = Array(text.utf8)
        guard bytes.count == 36 else { return false }
        return bytes.enumerated().allSatisfy { index, byte in
            [8, 13, 18, 23].contains(index) ? byte == UInt8(ascii: "-") : hexValue(byte) != nil
        }
    }
}
