public struct Transfer: Sendable, Hashable, Codable {
    public var fromId: String
    public var toId: String
    public var amountMinor: Int64

    public init(fromId: String, toId: String, amountMinor: Int64) {
        self.fromId = fromId
        self.toId = toId
        self.amountMinor = amountMinor
    }
}

public struct Totals: Sendable, Hashable {
    public var totalMinor: Int64
    public var paidByMember: [String: Int64]
    public var balances: [String: Int64]
    public var transfers: [Transfer]
    /// Amount per person when every expense is shared by the whole group, otherwise nil.
    public var perPersonMinor: Int64?
    /// What each person consumed, and the total of each category. Both add up to the total.
    public var consumedByMember: [String: Int64]
    public var byCategory: [String: Int64]
}

public enum Ledger {
    /// Identifiers are ordered byte by byte, the same on every platform.
    static func ordered(_ lhs: String, _ rhs: String) -> Bool {
        lhs.utf8.lexicographicallyPrecedes(rhs.utf8)
    }

    /// Equal parts; leftover units go one by one to participants sorted by id.
    public static func split(_ totalMinor: Int64, among participantIds: some Sequence<String>) -> [String: Int64] {
        let ids = Set(participantIds).sorted(by: ordered)
        guard !ids.isEmpty else { return [:] }
        let count = Int64(ids.count)
        let share = totalMinor / count
        let remainder = totalMinor % count
        let step: Int64 = remainder < 0 ? -1 : 1
        let extra = Int(remainder.magnitude)
        var result: [String: Int64] = [:]
        for (index, id) in ids.enumerated() {
            result[id] = share + (index < extra ? step : 0)
        }
        return result
    }

    /// The amount in the trip's currency, or nil when the stored rate is unusable or the amount,
    /// which may come from another phone, is out of range.
    public static func baseAmount(_ expense: Expense, baseCurrency: String) -> Int64? {
        let amount = Money.toBase(
            amountMinor: expense.amountMinor, currency: expense.currency,
            rateToBase: expense.rateToBase, baseCurrency: baseCurrency)
        guard let amount, amount.magnitude <= Money.maxMinor.magnitude else { return nil }
        return amount
    }

    /// What each participant consumed of an expense, in the trip's currency. Nil when the expense
    /// does not count: no participants or no usable rate.
    public static func shares(_ expense: Expense, baseCurrency: String) -> [String: Int64]? {
        guard !expense.participantIds.isEmpty, let total = baseAmount(expense, baseCurrency: baseCurrency)
        else { return nil }
        guard let items = Itemization.lines(of: expense) else { return split(total, among: expense.participantIds) }
        let weights = Itemization.weights(
            total: expense.amountMinor, items: items, participantIds: expense.participantIds)
        // Absurd figures from another phone: as if there were no breakdown.
        return Itemization.apportion(total, weights: weights) ?? split(total, among: expense.participantIds)
    }

    /// The same total by category. "Sin desglosar" belongs to the category of the expense.
    private static func parts(
        _ expense: Expense, total: Int64, categories: Categories
    ) -> [String: Int64] {
        let own = categories.resolve(expense.category)
        guard let items = Itemization.lines(of: expense) else { return [own: total] }
        var weights: [String: Int64] = [:]
        for item in items {
            weights[item.category.map(categories.resolve) ?? own, default: 0] += item.amountMinor
        }
        weights[own, default: 0] += Itemization.unitemized(expense) ?? 0
        return Itemization.apportion(total, weights: weights.mapValues { Wide($0) }) ?? [own: total]
    }

    /// Positive means the group owes this member; the balances always add up to zero.
    public static func balances(_ expenses: [Expense], baseCurrency: String) -> [String: Int64] {
        var result: [String: Int64] = [:]
        for expense in expenses {
            guard let total = baseAmount(expense, baseCurrency: baseCurrency),
                  let shares = shares(expense, baseCurrency: baseCurrency)
            else { continue }
            result[expense.payerId, default: 0] += total
            for (id, share) in shares {
                result[id, default: 0] -= share
            }
        }
        return result
    }

    /// The largest debtor pays the largest creditor, repeatedly; ties are broken by id.
    public static func settle(_ balances: [String: Int64]) -> [Transfer] {
        var open = balances.filter { $0.value != 0 }
        var transfers: [Transfer] = []
        func first(_ entries: [String: Int64]) -> (key: String, value: Int64)? {
            entries.min { a, b in
                a.value.magnitude != b.value.magnitude
                    ? a.value.magnitude > b.value.magnitude
                    : ordered(a.key, b.key)
            }
        }
        while let debtor = first(open.filter { $0.value < 0 }),
              let creditor = first(open.filter { $0.value > 0 }) {
            let amount = min(-debtor.value, creditor.value)
            transfers.append(Transfer(fromId: debtor.key, toId: creditor.key, amountMinor: amount))
            open[debtor.key] = debtor.value + amount
            open[creditor.key] = creditor.value - amount
            open = open.filter { $0.value != 0 }
        }
        return transfers
    }

    public static func totals(
        _ expenses: [Expense], baseCurrency: String, memberIds: [String], categories: Categories = Categories()
    ) -> Totals {
        var total: Int64 = 0
        var paid: [String: Int64] = [:]
        var counted: [Expense] = []
        var consumed: [String: Int64] = [:]
        var byCategory: [String: Int64] = [:]
        for expense in expenses where !expense.participantIds.isEmpty {
            guard let amount = baseAmount(expense, baseCurrency: baseCurrency) else { continue }
            counted.append(expense)
            total += amount
            paid[expense.payerId, default: 0] += amount
            for (id, share) in shares(expense, baseCurrency: baseCurrency) ?? [:] { consumed[id, default: 0] += share }
            for (category, part) in parts(expense, total: amount, categories: categories) {
                byCategory[category, default: 0] += part
            }
        }
        let balances = balances(counted, baseCurrency: baseCurrency)
        let everyone = Set(memberIds)
        let shared = !everyone.isEmpty && counted.allSatisfy {
            Set($0.participantIds) == everyone && !Itemization.restricts($0)
        }
        return Totals(
            totalMinor: total, paidByMember: paid, balances: balances, transfers: settle(balances),
            perPersonMinor: shared && !counted.isEmpty ? total / Int64(everyone.count) : nil,
            consumedByMember: consumed, byCategory: byCategory.filter { $0.value != 0 })
    }
}
