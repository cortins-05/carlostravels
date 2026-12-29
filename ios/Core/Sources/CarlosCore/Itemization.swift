/// One line of a ticket. `amountMinor` is in the currency of the expense and can be negative.
public struct ExpenseItem: Codable, Sendable, Hashable, Identifiable {
    public var id: String
    public var name: String
    public var quantity: String?
    public var amountMinor: Int64
    public var category: String?
    /// Who shares this line; only in an expense. Nil means everyone in the expense.
    public var participantIds: [String]?
    /// Only in a reading, never in an expense.
    public var suggestedCategory: String?

    public init(id: String, name: String, quantity: String? = nil, amountMinor: Int64,
                category: String? = nil, participantIds: [String]? = nil, suggestedCategory: String? = nil) {
        self.id = id
        self.name = name
        self.quantity = quantity
        self.amountMinor = amountMinor
        self.category = category
        self.participantIds = participantIds
        self.suggestedCategory = suggestedCategory
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        self.init(
            id: try values.decode(String.self, forKey: .id),
            name: try values.decode(String.self, forKey: .name),
            quantity: try values.decodeIfPresent(String.self, forKey: .quantity),
            amountMinor: try values.decode(Int64.self, forKey: .amountMinor),
            category: try values.decodeIfPresent(String.self, forKey: .category),
            participantIds: try values.decodeIfPresent([String].self, forKey: .participantIds),
            suggestedCategory: (try? values.decodeIfPresent(String.self, forKey: .suggestedCategory)) ?? nil)
    }
}

/// The exact rules of docs/desglose.md, the same on both platforms.
public enum Itemization {
    public static let maxLines = 200

    /// The lines when they can be used at all: otherwise the whole breakdown is ignored.
    public static func usable(_ items: [ExpenseItem]?) -> [ExpenseItem]? {
        guard let items, (1...maxLines).contains(items.count),
              items.allSatisfy({ $0.amountMinor.magnitude <= Money.maxMinor.magnitude })
        else { return nil }
        return items
    }

    /// The breakdown that takes part in the accounts of an expense.
    public static func lines(of expense: Expense) -> [ExpenseItem]? {
        expense.amountMinor.magnitude <= Money.maxMinor.magnitude ? usable(expense.items) : nil
    }

    /// "Sin desglosar": what the total has and the lines do not. Nil without a breakdown.
    public static func unitemized(_ expense: Expense) -> Int64? {
        lines(of: expense).map { expense.amountMinor - $0.reduce(0) { $0 + $1.amountMinor } }
    }

    /// Who shares a line: its people that are also in the expense, or everyone in it.
    public static func participants(of item: ExpenseItem, in participantIds: [String]) -> Set<String> {
        let everyone = Set(participantIds)
        let chosen = everyone.intersection(item.participantIds ?? [])
        return chosen.isEmpty ? everyone : chosen
    }

    /// True when some line is not shared by everyone in the expense.
    public static func restricts(_ expense: Expense) -> Bool {
        let everyone = Set(expense.participantIds)
        return lines(of: expense)?.contains { participants(of: $0, in: expense.participantIds) != everyone } ?? false
    }

    /// What each person weighs in the original currency, exactly: every weight is a numerator over
    /// one common denominator, so nothing is rounded here. The weights add up to `total`.
    static func weights(total: Int64, items: [ExpenseItem], participantIds: [String]) -> [String: Wide] {
        let everyone = Set(participantIds)
        let shared = items.map { participants(of: $0, in: participantIds) }
        // Least common multiple of the number of people of each line.
        let common = Set(shared.map(\.count)).reduce(Wide(1)) { common, count in
            common * Wide(Int64(count / gcd(common, count)))
        }
        var result = Dictionary(uniqueKeysWithValues: everyone.map { ($0, Wide(0)) })
        for (item, people) in zip(items, shared) {
            let part = Wide(item.amountMinor) * common.floorDivided(by: Wide(Int64(people.count))).quotient
            for id in people { result[id, default: Wide(0)] = result[id, default: Wide(0)] + part }
        }
        let difference = Wide(total) * common - result.values.reduce(Wide(0), +)
        let sum = result.values.filter { $0.signum > 0 }.reduce(Wide(0), +)
        if sum.isZero {
            // Nobody has a positive subtotal: the difference goes in equal parts.
            let count = Wide(Int64(everyone.count))
            return result.mapValues { $0 * count + difference }
        }
        return result.mapValues { $0.signum > 0 ? $0 * (sum + difference) : $0 * sum }
    }

    private static func gcd(_ value: Wide, _ count: Int) -> Int {
        var a = count
        var b = Int(value.floorDivided(by: Wide(Int64(count))).remainder.int64 ?? 0)
        while b != 0 { (a, b) = (b, a % b) }
        return a
    }

    /// Splits `total` in proportion to the weights, rounding once by the largest remainder, ties by
    /// key. All zero when the weights add up to zero. Nil when a part is beyond what an amount may be.
    static func apportion(_ total: Int64, weights: [String: Wide]) -> [String: Int64]? {
        var sum = weights.values.reduce(Wide(0), +)
        guard !sum.isZero else { return weights.mapValues { _ in 0 } }
        let flipped = sum.signum < 0
        if flipped { sum = -sum }
        var shares: [String: Int64] = [:]
        var remainders: [(key: String, value: Wide)] = []
        var left = Wide(total)
        for (key, weight) in weights {
            let numerator = Wide(total) * weight
            let (quotient, remainder) = (flipped ? -numerator : numerator).floorDivided(by: sum)
            guard let share = quotient.int64 else { return nil }
            shares[key] = share
            left = left - quotient
            remainders.append((key, remainder))
        }
        remainders.sort { $0.value != $1.value ? $1.value < $0.value : Ledger.ordered($0.key, $1.key) }
        // The remainders add up to `left` times the sum, so there are fewer units than keys.
        for index in 0..<Int(left.int64 ?? 0) { shares[remainders[index].key]! += 1 }
        guard shares.values.allSatisfy({ $0.magnitude <= Money.maxMinor.magnitude }) else { return nil }
        return shares
    }
}
