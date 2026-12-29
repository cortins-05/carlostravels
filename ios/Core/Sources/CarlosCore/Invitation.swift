import Foundation

/// The group of phones that share trips.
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
}

/// The link that the QR code carries. It says which family to join and grants no access:
/// everything in it is untrusted. The rules are written down in docs/vectores/README.md.
public enum Invitation {
    public static let webPrefix = "https://cortins-05.github.io/carlostravels/unirse/#"
    public static let appPrefix = "carlostravels://unirse?"
    public static let maxLinkLength = 2048
    public static let maxNameLength = 40

    public static func parse(_ link: String) throws(InvitationError) -> Family {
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

        guard isExactly(values[Array("v".utf8)], "1") else { throw .version }
        guard let id = values[Array("f".utf8)], isUUID(id) else { throw .familyId }
        guard let name = values[Array("n".utf8)], isValidName(name) else { throw .name }
        return Family(id: id.lowercased(), name: name)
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

    public static func webLink(_ family: Family) -> String { webPrefix + query(family) }

    public static func appLink(_ family: Family) -> String { appPrefix + query(family) }

    private static func query(_ family: Family) -> String {
        "v=1&f=\(family.id)&n=\(encode(family.name))"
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

/// What accepting an invitation would do, so that the confirmation screen can say it.
public enum JoinEffect: Sendable, Hashable {
    case alreadyMember
    /// `current` is the family being left, `sharesTrips` whether this phone already has trips.
    case join(current: Family?, sharesTrips: Bool)

    public static func of(_ invited: Family, current: Family?, hasTrips: Bool) -> JoinEffect {
        current?.id == invited.id ? .alreadyMember : .join(current: current, sharesTrips: hasTrips || current != nil)
    }
}
