/// A signed integer of any size, with just what the exact split of a breakdown needs: the common
/// denominator of many lines does not fit in 128 bits.
struct Wide: Sendable, Equatable, Comparable {
    private var negative = false
    /// Little endian, without leading zeros: zero has none.
    private var limbs: [UInt32] = []

    init(_ value: Int64) {
        negative = value < 0
        var rest = value.magnitude
        while rest != 0 {
            limbs.append(UInt32(truncatingIfNeeded: rest))
            rest >>= 32
        }
    }

    private init(negative: Bool, limbs: [UInt32]) {
        var trimmed = limbs
        while trimmed.last == 0 { trimmed.removeLast() }
        self.limbs = trimmed
        self.negative = negative && !trimmed.isEmpty
    }

    var isZero: Bool { limbs.isEmpty }
    var signum: Int { limbs.isEmpty ? 0 : (negative ? -1 : 1) }

    /// Nil when it does not fit.
    var int64: Int64? {
        guard limbs.count <= 2 else { return nil }
        var magnitude: UInt64 = 0
        for limb in limbs.reversed() { magnitude = magnitude << 32 | UInt64(limb) }
        guard magnitude <= UInt64(Int64.max) else { return nil }
        return negative ? -Int64(magnitude) : Int64(magnitude)
    }

    private static func compare(_ a: [UInt32], _ b: [UInt32]) -> Int {
        if a.count != b.count { return a.count < b.count ? -1 : 1 }
        for index in a.indices.reversed() where a[index] != b[index] { return a[index] < b[index] ? -1 : 1 }
        return 0
    }

    private static func add(_ a: [UInt32], _ b: [UInt32]) -> [UInt32] {
        var result: [UInt32] = []
        var carry: UInt64 = 0
        for index in 0..<max(a.count, b.count) {
            carry += UInt64(index < a.count ? a[index] : 0) + UInt64(index < b.count ? b[index] : 0)
            result.append(UInt32(truncatingIfNeeded: carry))
            carry >>= 32
        }
        if carry != 0 { result.append(UInt32(carry)) }
        return result
    }

    /// `a` must not be smaller than `b`.
    private static func subtract(_ a: [UInt32], _ b: [UInt32]) -> [UInt32] {
        var result: [UInt32] = []
        var borrow: Int64 = 0
        for index in a.indices {
            var value = Int64(a[index]) - Int64(index < b.count ? b[index] : 0) - borrow
            borrow = value < 0 ? 1 : 0
            if value < 0 { value += 1 << 32 }
            result.append(UInt32(value))
        }
        while result.last == 0 { result.removeLast() }
        return result
    }

    static prefix func - (value: Wide) -> Wide { Wide(negative: !value.negative, limbs: value.limbs) }

    static func + (a: Wide, b: Wide) -> Wide {
        if a.negative == b.negative { return Wide(negative: a.negative, limbs: add(a.limbs, b.limbs)) }
        return compare(a.limbs, b.limbs) >= 0
            ? Wide(negative: a.negative, limbs: subtract(a.limbs, b.limbs))
            : Wide(negative: b.negative, limbs: subtract(b.limbs, a.limbs))
    }

    static func - (a: Wide, b: Wide) -> Wide { a + -b }

    static func * (a: Wide, b: Wide) -> Wide {
        var result = [UInt32](repeating: 0, count: a.limbs.count + b.limbs.count)
        for (i, x) in a.limbs.enumerated() {
            var carry: UInt64 = 0
            for (j, y) in b.limbs.enumerated() {
                // At most (2^32 - 1)^2 + 2 (2^32 - 1), which is exactly 2^64 - 1.
                let value = UInt64(x) * UInt64(y) + UInt64(result[i + j]) + carry
                result[i + j] = UInt32(truncatingIfNeeded: value)
                carry = value >> 32
            }
            result[i + b.limbs.count] = UInt32(carry)
        }
        return Wide(negative: a.negative != b.negative, limbs: result)
    }

    static func < (a: Wide, b: Wide) -> Bool {
        if a.negative != b.negative { return a.negative }
        return compare(a.limbs, b.limbs) == (a.negative ? 1 : -1)
    }

    /// Quotient rounded towards minus infinity and a remainder in `0..<divisor`, which is positive.
    func floorDivided(by divisor: Wide) -> (quotient: Wide, remainder: Wide) {
        var quotient = [UInt32](repeating: 0, count: limbs.count)
        var rest: [UInt32] = []
        for bit in stride(from: limbs.count * 32 - 1, through: 0, by: -1) {
            rest = Self.add(rest, rest)
            if limbs[bit / 32] >> (bit % 32) & 1 == 1 { rest = Self.add(rest, [1]) }
            if Self.compare(rest, divisor.limbs) >= 0 {
                rest = Self.subtract(rest, divisor.limbs)
                quotient[bit / 32] |= 1 << (bit % 32)
            }
        }
        var result = Wide(negative: false, limbs: quotient)
        var remainder = Wide(negative: false, limbs: rest)
        if negative {
            result = -result
            if !remainder.isZero {
                result = result - Wide(1)
                remainder = divisor - remainder
            }
        }
        return (result, remainder)
    }
}
