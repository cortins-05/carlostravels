import Foundation
import Testing

@testable import CarlosCore

/// SplitMix64: the same seed gives the same case on every run and platform.
struct Seeded: RandomNumberGenerator {
    var state: UInt64
    init(_ seed: Int) { state = UInt64(seed) &* 0x9E37_79B9_7F4A_7C15 &+ 1 }
    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }
}

private func uuid(_ random: inout Seeded) -> String {
    let head = String(Int.random(in: 0x1000_0000...0xffff_ffff, using: &random), radix: 16)
    return "\(head)-0000-4000-8000-000000000000"
}

private func amount(_ random: inout Seeded) -> Int64 {
    switch Int.random(in: 0..<4, using: &random) {
    case 0: .random(in: 0..<10, using: &random)
    case 1: .random(in: 1..<100_000, using: &random)
    case 2: .random(in: 1..<100_000_000, using: &random)
    default: .random(in: 1_000_000_000_000..<1_000_000_000_000_000, using: &random)
    }
}

private func grouped(_ whole: Int64, _ separator: String) -> String {
    var text = String(whole)
    var index = text.count - 3
    while index > 0 {
        text.insert(contentsOf: separator, at: text.index(text.startIndex, offsetBy: index))
        index -= 3
    }
    return text
}

@Suite struct MoneyProperties {
    let currencies = ["EUR", "USD", "JPY", "KWD", "CLF"]

    @Test func sharesAddUpAndIgnoreOrder() {
        for seed in 0..<3_000 {
            var random = Seeded(seed)
            let ids = (0..<Int.random(in: 1..<14, using: &random)).map { _ in uuid(&random) }
            let total = amount(&random)
            let shares = Ledger.split(total, among: ids)
            #expect(shares.values.reduce(0, +) == total, "seed \(seed)")
            #expect(shares.values.max()! - shares.values.min()! <= 1, "seed \(seed)")
            #expect(Ledger.split(total, among: ids.shuffled(using: &random) + [ids[0]]) == shares, "seed \(seed)")
            let byId = Set(ids).sorted().map { shares[$0]! }
            #expect(byId == byId.sorted(by: >), "seed \(seed)")
        }
    }

    @Test func balancesAreZeroSumAndSettle() {
        for seed in 0..<1_500 {
            var random = Seeded(seed)
            let people = Array(Set((0..<Int.random(in: 1..<9, using: &random)).map { _ in uuid(&random) })).sorted()
            let base = currencies.randomElement(using: &random)!
            let expenses = (0..<Int.random(in: 0..<25, using: &random)).map { _ in
                let currency = currencies.randomElement(using: &random)!
                let rates = ["0.0061", "163.45", "0.92", "3", "0.5", "1.000001"]
                let rate = currency == base ? "1" : rates.randomElement(using: &random)!
                let payer = people.randomElement(using: &random)!
                let count = Int.random(in: 0...people.count, using: &random)
                return Expense(
                    authorId: payer, payerId: payer, title: "x",
                    amountMinor: .random(in: 1..<10_000_000, using: &random), currency: currency,
                    rateToBase: rate, day: "2026-10-09",
                    participantIds: Array(people.shuffled(using: &random).prefix(count)))
            }
            let totals = Ledger.totals(expenses, baseCurrency: base, memberIds: people)
            #expect(totals.balances.values.reduce(0, +) == 0, "seed \(seed)")
            #expect(totals.paidByMember.values.reduce(0, +) == totals.totalMinor, "seed \(seed)")
            var left = totals.balances
            for transfer in totals.transfers {
                #expect(transfer.amountMinor > 0 && transfer.fromId != transfer.toId, "seed \(seed)")
                left[transfer.fromId, default: 0] += transfer.amountMinor
                left[transfer.toId, default: 0] -= transfer.amountMinor
            }
            #expect(left.values.allSatisfy { $0 == 0 }, "seed \(seed)")
            let involved = totals.balances.values.filter { $0 != 0 }.count
            #expect(totals.transfers.count <= max(0, involved - 1), "seed \(seed)")
            let shuffled = expenses.shuffled(using: &random)
            #expect(Ledger.totals(shuffled, baseCurrency: base, memberIds: people.reversed()) == totals, "seed \(seed)")
        }
    }

    @Test func conversionRoundsHalfUp() {
        for seed in 0..<5_000 {
            var random = Seeded(seed)
            let from = currencies.randomElement(using: &random)!
            let to = currencies.filter { $0 != from }.randomElement(using: &random)!
            let scale = Int.random(in: 0..<7, using: &random)
            var digits = Int64.random(in: 1..<100_000, using: &random)
            if Bool.random(using: &random) { digits = digits * 10 + 5 }
            var rate = String(digits)
            if scale > 0 {
                if rate.count <= scale { rate = String(repeating: "0", count: scale + 1 - rate.count) + rate }
                rate.insert(".", at: rate.index(rate.endIndex, offsetBy: -scale))
            }
            let value = Int64.random(in: 0..<10_000_000, using: &random)
            func ten(_ n: Int) -> Int128 { (0..<n).reduce(1) { r, _ in r * 10 } }
            let numerator = Int128(value) * Int128(digits) * ten(Money.decimals(to))
            let divisor = ten(scale + Money.decimals(from))
            let expected = Int64((2 * numerator + divisor) / (2 * divisor))
            let actual = Money.toBase(amountMinor: value, currency: from, rateToBase: rate, baseCurrency: to)
            #expect(actual == expected, "seed \(seed): \(value) \(from) x \(rate) -> \(to)")
        }
    }

    @Test func typedSpanishAndEnglishAmountsAreReadBack() {
        for seed in 0..<5_000 {
            var random = Seeded(seed)
            let currency = ["EUR", "JPY", "KWD"].randomElement(using: &random)!
            let decimals = Money.decimals(currency)
            let minor = amount(&random)
            let unit: Int64 = [1, 10, 100, 1000][decimals]
            let whole = minor / unit
            var fraction = String(minor % unit)
            fraction = String(repeating: "0", count: max(0, decimals - fraction.count)) + fraction
            var typed = [Money.input(minor, currency: currency)]
            if decimals > 0 {
                typed += [
                    "\(whole).\(fraction)", "\(grouped(whole, ".")),\(fraction)",
                    "\(grouped(whole, ",")).\(fraction)", " \(grouped(whole, " ")),\(fraction) ",
                ]
            } else {
                typed.append(grouped(whole, "."))
            }
            for text in typed {
                #expect(Money.parse(text, currency: currency) == minor, "seed \(seed): '\(text)' \(currency)")
            }
        }
    }

    @Test func junkNeverCrashesNorGoesNegative() {
        let alphabet = Array("0123456789,. -+eE€abc\u{00a0}\t")
        for seed in 0..<20_000 {
            var random = Seeded(seed)
            let text = String((0..<Int.random(in: 0..<24, using: &random)).map { _ in
                alphabet.randomElement(using: &random)!
            })
            let currency = currencies.randomElement(using: &random)!
            if let value = Money.parse(text, currency: currency) {
                #expect((0...Money.maxMinor).contains(value), "seed \(seed): '\(text)'")
                #expect(!text.contains { "-+eE".contains($0) }, "seed \(seed): '\(text)'")
            }
            _ = Money.parseRate(text)
        }
    }
}

@Suite struct AbsurdPhotoData {
    let zone = TimeZone(identifier: "Europe/Madrid")!

    @Test(arguments: ["0000:00:00 00:00:00", "1970:01:01 00:00:00", "2026:13:40 00:00:00", "ayer", ""])
    func impossibleDates(text: String) {
        #expect(PhotoMetadata.takenAt(text, offset: nil, fallback: zone) == nil)
    }

    @Test(arguments: ["2026:10:10 24:00:00", "2026:10:10 99:99:99"])
    func impossibleTimes(text: String) {
        // Android ignores these; accepting them would move the photo to another moment.
        #expect(PhotoMetadata.takenAt(text, offset: nil, fallback: zone) == nil)
    }

    @Test func nonsenseOffsetFallsBack() {
        let parsed = PhotoMetadata.takenAt("2026:10:10 11:05:00", offset: "+ab:cd", fallback: zone)
        #expect(parsed?.millis == 1_791_623_100_000)
    }

    @Test func impossiblePositions() {
        for (lat, lng) in [(Double.nan, 1.0), (1.0, Double.infinity), (200, 0), (0, 500), (0, 0)] {
            #expect(PhotoMetadata.coordinate(lat: lat, latRef: "N", lng: lng, lngRef: "E") == nil, "\(lat) \(lng)")
        }
        #expect(PhotoMetadata.coordinate(lat: nil, latRef: nil, lng: 1, lngRef: "E") == nil)
    }

    @Test func extremeSizes() {
        #expect(PhotoMetadata.fitted(width: 100_000, height: 1) == (2560, 1))
        #expect(PhotoMetadata.fitted(width: 0, height: 0) == (0, 0))
    }
}
