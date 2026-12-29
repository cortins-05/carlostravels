/// One line of a ticket. `amountMinor` is in the currency of the expense and can be negative.
public struct ExpenseItem: Codable, Sendable, Hashable, Identifiable {
    public var id: String
    public var name: String
    public var quantity: String?
    public var amountMinor: Int64
    public var category: String?
    /// Who shares this line; only in an expense. Nil means everyone in the expense.
    public var participantIds: [String]?

    public init(id: String, name: String, quantity: String? = nil, amountMinor: Int64,
                category: String? = nil, participantIds: [String]? = nil) {
        self.id = id
        self.name = name
        self.quantity = quantity
        self.amountMinor = amountMinor
        self.category = category
        self.participantIds = participantIds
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

    /// What each person weighs in the original currency. The weights add up to `total`.
    static func weights(total: Int64, items: [ExpenseItem], participantIds: [String]) -> [String: Int64] {
        var result = Dictionary(uniqueKeysWithValues: Set(participantIds).map { ($0, Int64(0)) })
        for item in items {
            for (id, part) in Ledger.split(item.amountMinor, among: participants(of: item, in: participantIds)) {
                result[id, default: 0] += part
            }
        }
        let difference = total - items.reduce(0) { $0 + $1.amountMinor }
        let positive = result.filter { $0.value > 0 }.keys.sorted(by: Ledger.ordered)
        guard !positive.isEmpty else {
            for (id, part) in Ledger.split(difference, among: participantIds) { result[id, default: 0] += part }
            return result
        }
        let subtotals = result
        let sum = positive.reduce(Int128(0)) { $0 + Int128(subtotals[$1]!) }
        // Int128 division truncates towards zero, as the rule asks.
        var parts = positive.map { Int64(Int128(difference) * Int128(subtotals[$0]!) / sum) }
        let left = difference - parts.reduce(0, +)
        for index in 0..<Int(left.magnitude) { parts[index] += left.signum() }
        for (id, part) in zip(positive, parts) { result[id, default: 0] += part }
        return result
    }

    /// Splits `total` according to weights by the largest remainder, ties by key.
    static func apportion(_ total: Int64, weights: [String: Int64]) -> [String: Int64] {
        var sum = weights.values.reduce(Int128(0)) { $0 + Int128($1) }
        guard sum != 0 else { return weights.mapValues { _ in 0 } }
        let sign: Int128 = sum < 0 ? -1 : 1
        sum *= sign
        var shares: [String: Int64] = [:]
        var remainders: [(key: String, value: Int128)] = []
        var left = total
        for (key, weight) in weights {
            let numerator = Int128(total) * Int128(weight) * sign
            var quotient = numerator / sum
            var remainder = numerator % sum
            // Floor, not truncation.
            if remainder < 0 {
                quotient -= 1
                remainder += sum
            }
            shares[key] = Int64(quotient)
            left -= Int64(quotient)
            remainders.append((key, remainder))
        }
        remainders.sort { $0.value != $1.value ? $0.value > $1.value : Ledger.ordered($0.key, $1.key) }
        for index in 0..<Int(max(0, left)) { shares[remainders[index].key]! += 1 }
        return shares
    }

    static func category(_ code: String) -> String {
        ExpenseCategory(rawValue: code)?.rawValue ?? ExpenseCategory.other.rawValue
    }
}
