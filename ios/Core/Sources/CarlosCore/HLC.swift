import Foundation

/// Lowercase UUID, as the contract requires for every identifier.
public func newID() -> String { UUID().uuidString.lowercased() }

/// Hybrid logical clock: UTC milliseconds (15 digits), counter (4 digits) and device id.
/// The encoded form is compared as text.
public struct HLC: Sendable, Hashable, Comparable {
    public static let maxCounter = 9999
    public static let maxDeviceIdLength = 64
    /// How far ahead of the local clock a stamp from another phone may be.
    public static let maxAheadMillis: Int64 = 24 * 60 * 60 * 1000

    public var millis: Int64
    public var counter: Int
    public var deviceId: String

    public init(millis: Int64, counter: Int, deviceId: String) {
        self.millis = millis
        self.counter = counter
        self.deviceId = deviceId
    }

    public init?(_ text: String) {
        let parts = text.split(separator: "-", maxSplits: 2, omittingEmptySubsequences: false)
        guard parts.count == 3,
              parts[0].utf8.count == 15, parts[0].utf8.allSatisfy(Self.isDigit),
              parts[1].utf8.count == 4, parts[1].utf8.allSatisfy(Self.isDigit),
              (1...Self.maxDeviceIdLength).contains(parts[2].utf8.count),
              parts[2].utf8.allSatisfy(Self.isDeviceIdByte),
              let millis = Int64(parts[0]), let counter = Int(parts[1])
        else { return nil }
        self.init(millis: millis, counter: counter, deviceId: String(parts[2]))
    }

    private static func isDigit(_ byte: UInt8) -> Bool { byte >= 48 && byte <= 57 }

    private static func isDeviceIdByte(_ byte: UInt8) -> Bool {
        isDigit(byte) || (byte >= 65 && byte <= 90) || (byte >= 97 && byte <= 122) || byte == 45
    }

    /// True for a stamp too far in the future to be accepted yet.
    public func isTooFarAhead(now: Int64) -> Bool { millis > now + Self.maxAheadMillis }

    public var encoded: String {
        func pad(_ value: String, _ width: Int) -> String {
            String(repeating: "0", count: max(0, width - value.count)) + value
        }
        return "\(pad(String(millis), 15))-\(pad(String(counter), 4))-\(deviceId)"
    }

    public static func < (lhs: HLC, rhs: HLC) -> Bool { isNewer(rhs.encoded, than: lhs.encoded) }

    /// Text comparison of two encoded clocks, byte by byte (the same on every platform).
    public static func isNewer(_ lhs: String, than rhs: String) -> Bool {
        rhs.utf8.lexicographicallyPrecedes(lhs.utf8)
    }
}

/// Issues strictly increasing timestamps, even if the wall clock goes backwards.
public struct HLCClock: Sendable {
    public let deviceId: String
    private var millis: Int64 = 0
    private var counter = 0

    public init(deviceId: String) { self.deviceId = deviceId }

    /// Records a timestamp seen in storage or coming from another device.
    public mutating func observe(_ text: String) {
        guard let seen = HLC(text) else { return }
        if seen.millis > millis || (seen.millis == millis && seen.counter > counter) {
            millis = seen.millis
            counter = seen.counter
        }
    }

    public mutating func tick(now: Int64) -> String {
        if now > millis {
            millis = now
            counter = 0
        } else if counter < HLC.maxCounter {
            counter += 1
        } else {
            millis += 1
            counter = 0
        }
        return HLC(millis: millis, counter: counter, deviceId: deviceId).encoded
    }
}
