import Foundation

/// A ticket that no live expense refers to yet. Derived, never stored.
public struct PendingReceipt: Sendable, Hashable, Identifiable {
    public enum State: String, Sendable {
        case waiting, ready, failed
    }

    public var receipt: Record<Receipt>
    public var state: State
    /// The successful reading to propose, when there is one.
    public var proposal: ReceiptReading?
    public var proposalId: String?
    public var id: String { receipt.id }
}

public enum Receipts {
    public static let maxFailedAttemptsPerDevice = 2

    public static func pending(
        receipts: [Record<Receipt>], readings: [Record<ReceiptReading>], expenses: [Record<Expense>]
    ) -> [PendingReceipt] {
        let confirmed = Set(expenses.compactMap { $0.value.receiptMediaId })
        let byReceipt = Dictionary(grouping: readings, by: { $0.value.receiptId })
        return receipts
            .filter { !confirmed.contains($0.value.mediaId) }
            .sorted {
                $0.value.createdAt != $1.value.createdAt
                    ? $0.value.createdAt < $1.value.createdAt
                    : Ledger.ordered($0.id, $1.id)
            }
            .map { receipt in
                let own = byReceipt[receipt.id] ?? []
                let best = own.filter { $0.value.ok }.max { HLC.isNewer($1.hlc, than: $0.hlc) }
                let state: PendingReceipt.State =
                    best != nil ? .ready : (own.isEmpty ? .waiting : .failed)
                return PendingReceipt(receipt: receipt, state: state, proposal: best?.value, proposalId: best?.id)
            }
    }

    /// Next ticket this device should try to read: pending, without a successful reading, failed
    /// here fewer than twice and not yet tried in this session.
    public static func nextToRead(
        pending: [PendingReceipt], readings: [Record<ReceiptReading>], deviceId: String,
        skip: Set<String> = []
    ) -> PendingReceipt? {
        pending.first { item in
            item.state != .ready && !skip.contains(item.id)
                && readings.filter {
                    $0.value.receiptId == item.id && $0.value.readerDeviceId == deviceId && !$0.value.ok
                }.count < maxFailedAttemptsPerDevice
        }
    }

    /// Ticket media ids confirmed by more than one live expense.
    public static func duplicatedConfirmations(_ expenses: [Record<Expense>]) -> Set<String> {
        let counts = Dictionary(grouping: expenses.compactMap { $0.value.receiptMediaId }, by: { $0 })
        return Set(counts.filter { $0.value.count > 1 }.keys)
    }
}

/// What a reader proposes for a ticket. Every field is optional: doubtful data stays empty.
public struct ReceiptProposal: Sendable, Hashable {
    public var merchant: String?
    public var date: String?
    /// Minor units of `currency`, or of the trip's base currency when no currency was seen.
    public var amountMinor: Int64?
    public var currency: String?
    public var category: String?
    public var suggestedCategory: String?
    /// Read apart from the main fields; nil when that did not work.
    public var items: [ExpenseItem]?

    /// A reading is only useful, and only marked ok, when it found the total.
    public var ok: Bool { amountMinor != nil }

    public init(merchant: String? = nil, date: String? = nil, amountMinor: Int64? = nil,
                currency: String? = nil, category: String? = nil, suggestedCategory: String? = nil,
                items: [ExpenseItem]? = nil) {
        self.merchant = merchant
        self.date = date
        self.amountMinor = amountMinor
        self.currency = currency
        self.category = category
        self.suggestedCategory = suggestedCategory
        self.items = items
    }

    /// Discards from the model's answer anything that does not validate. The total must also
    /// appear in the recognised text, so that an invented figure is never proposed.
    public static func validated(
        merchant: String?, date: String?, total: String?, currency: String?, category: String?,
        recognizedText: String, baseCurrency: String, suggestedCategory: String? = nil,
        categories: Categories = Categories()
    ) -> ReceiptProposal {
        func clean(_ value: String?) -> String? {
            guard let value = value?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !value.isEmpty, value.lowercased() != "null" else { return nil }
            return value
        }
        let code = clean(currency)?.uppercased()
        let validCurrency = code.flatMap { Money.isCurrency($0) ? $0 : nil }
        let used = validCurrency ?? baseCurrency
        var amount = clean(total).flatMap { Money.parse($0, currency: used) }
        if let found = amount, found <= 0 || !amounts(in: recognizedText, currency: used).contains(found) {
            amount = nil
        }
        let day = clean(date).flatMap { text -> String? in
            guard let parsed = CalendarDay(text), (2000...2100).contains(parsed.year) else { return nil }
            return parsed.text
        }
        return ReceiptProposal(
            merchant: clean(merchant).map { String($0.prefix(80)) },
            date: day,
            amountMinor: amount,
            currency: validCurrency,
            category: categories.id(for: clean(category)),
            suggestedCategory: clean(suggestedCategory).flatMap(Categories.clean))
    }

    /// Longest breakdown asked of a reader.
    public static let maxReadLines = 40

    /// A line as a reader proposes it.
    public struct ReadLine: Sendable {
        public var name: String
        public var quantity: String?
        public var amount: String?
        public var category: String?

        public var suggestedCategory: String?

        public init(name: String, quantity: String? = nil, amount: String? = nil, category: String? = nil,
                    suggestedCategory: String? = nil) {
            self.name = name
            self.quantity = quantity
            self.amount = amount
            self.category = category
            self.suggestedCategory = suggestedCategory
        }
    }

    /// Lines that add up or pay the total are not things bought.
    private static let notLines = ["total", "subtotal", "iva", "base imponible", "efectivo", "tarjeta", "cambio"]

    /// The breakdown that can be proposed. An amount that is not in the recognised text is doubtful
    /// and left at zero, to be checked by a person. No line is made up to reach the total.
    public static func validatedLines(
        _ lines: [ReadLine], recognizedText: String, currency: String, categories: Categories = Categories()
    ) -> [ExpenseItem]? {
        let written = amounts(in: recognizedText, currency: currency)
        let result = lines.prefix(maxReadLines).compactMap { line -> ExpenseItem? in
            let name = String(line.name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(80))
            // "TOTAL:" or "** IVA **" are the same words.
            let folded = name.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: nil)
                .trimmingCharacters(in: CharacterSet.alphanumerics.inverted)
            guard !name.isEmpty, !notLines.contains(where: { folded == $0 || folded.hasPrefix($0 + " ") })
            else { return nil }
            var text = line.amount?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let negative = text.hasPrefix("-") || text.hasSuffix("-")
            text = text.trimmingCharacters(in: CharacterSet(charactersIn: "-"))
            var amount = Money.parse(text, currency: currency) ?? 0
            if !written.contains(amount) { amount = 0 }
            let quantity = line.quantity?.trimmingCharacters(in: .whitespacesAndNewlines)
            return ExpenseItem(
                id: newID(), name: name, quantity: quantity.flatMap { $0.isEmpty ? nil : String($0.prefix(12)) },
                amountMinor: negative ? -amount : amount,
                category: categories.id(for: line.category),
                suggestedCategory: line.suggestedCategory.flatMap(Categories.clean))
        }
        return result.isEmpty ? nil : result
    }

    /// Every number of the text that can be read as an amount of the currency.
    static func amounts(in text: String, currency: String) -> Set<Int64> {
        var result: Set<Int64> = []
        var token = ""
        for character in text + " " {
            if (character.isASCII && character.isNumber) || character == "," || character == "." {
                token.append(character)
            } else if !token.isEmpty {
                let trimmed = token.trimmingCharacters(in: CharacterSet(charactersIn: ",."))
                if let value = Money.parse(trimmed, currency: currency) { result.insert(value) }
                token = ""
            }
        }
        return result
    }
}
