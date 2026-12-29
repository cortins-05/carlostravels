import Foundation

/// The address of the family's server, always as `https://domain[:port]`.
public enum ServerAddress {
    /// What a person types, tidied up; nil when it cannot be an address.
    public static func normalise(_ typed: String) -> String? {
        var text = Substring(typed.trimmingCharacters(in: .whitespacesAndNewlines))
        if text.unicodeScalars.count > 300 { return nil }
        if let range = text.range(of: "://") {
            let scheme = text[..<range.lowerBound]
            if !scheme.isEmpty && scheme.lowercased() != "https" { return nil }
            text = text[range.upperBound...]
        }
        if text.hasSuffix("/") { text = text.dropLast() }
        // A path, a user, a query or a fragment do not belong in the address.
        if text.unicodeScalars.contains(where: { "/@?#".unicodeScalars.contains($0) || $0.properties.isWhitespace }) {
            return nil
        }
        let parts = text.split(separator: ":", maxSplits: 1, omittingEmptySubsequences: false)
        var host = String(parts.first ?? "").lowercased()
        if host.hasSuffix(".") { host.removeLast() }
        let labels = host.split(separator: ".", omittingEmptySubsequences: false)
        guard host.utf8.count <= 253, labels.count >= 2, labels.allSatisfy(isLabel),
              // A top level domain has letters: this leaves out IP addresses.
              labels.last!.utf8.contains(where: { (0x61...0x7A).contains($0) })
        else { return nil }
        guard parts.count == 2 else { return "https://\(host)" }
        let port = parts[1]
        guard (1...5).contains(port.utf8.count), port.utf8.allSatisfy({ (0x30...0x39).contains($0) }),
              let number = Int(port), (1...65535).contains(number)
        else { return nil }
        return number == 443 ? "https://\(host)" : "https://\(host):\(number)"
    }

    private static func isLabel(_ label: Substring) -> Bool {
        let bytes = Array(label.utf8)
        func isLetterOrDigit(_ byte: UInt8) -> Bool { (0x61...0x7A).contains(byte) || (0x30...0x39).contains(byte) }
        guard (1...63).contains(bytes.count), isLetterOrDigit(bytes[0]), isLetterOrDigit(bytes[bytes.count - 1])
        else { return false }
        return bytes.allSatisfy { isLetterOrDigit($0) || $0 == UInt8(ascii: "-") }
    }

    /// Whether an address that came from elsewhere is already exactly in canonical form.
    public static func isCanonical(_ address: String) -> Bool {
        address.utf8.starts(with: "https://".utf8) && normalise(address).map { $0.utf8.elementsEqual(address.utf8) } == true
    }

    /// The part a person should look at.
    public static func host(_ address: String) -> String {
        address.hasPrefix("https://") ? String(address.dropFirst(8)) : address
    }
}
