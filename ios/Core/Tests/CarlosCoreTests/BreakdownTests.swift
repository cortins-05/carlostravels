import Foundation
import Testing

@testable import CarlosCore

private struct BreakdownFile: Decodable {
    struct Read: Decodable {
        let name: String
        let entity: String
        let data: [String: JSONValue]
        let items: [ExpenseItem]?
    }
    struct Expected: Decodable {
        let unitemized: [Int64?]
        let shares: [[String: Int64]?]
        let totalMinor: Int64
        let paid: [String: Int64]
        let consumed: [String: Int64]
        let balances: [String: Int64]
        let transfers: [Transfer]
        let perPersonMinor: Int64?
        let byCategory: [String: Int64]
    }
    struct Case: Decodable {
        let name: String
        let baseCurrency: String
        let memberIds: [String]
        let expenses: [Expense]
        let expected: Expected
    }
    let codec: [Read]
    let cases: [Case]
}

private func load() throws -> BreakdownFile {
    try Vectors.load("desglose.json", as: BreakdownFile.self)
}

private func nonZero(_ values: [String: Int64]) -> [String: Int64] { values.filter { $0.value != 0 } }

@Suite struct BreakdownVectors {
    @Test func codec() throws {
        for item in try load().codec {
            if item.entity == EntityType.expense {
                let expense = try #require(JSONCoding.entity(Expense.self, from: item.data), "\(item.name)")
                #expect(expense.items == item.items, "\(item.name)")
                let again = JSONCoding.entity(Expense.self, from: try JSONCoding.object(expense))
                #expect(again == expense, "\(item.name)")
            } else {
                let reading = try #require(JSONCoding.entity(ReceiptReading.self, from: item.data), "\(item.name)")
                #expect(reading.items == item.items, "\(item.name)")
            }
        }
    }

    @Test func accounts() throws {
        for item in try load().cases {
            let base = item.baseCurrency
            #expect(item.expenses.map(Itemization.unitemized) == item.expected.unitemized, "\(item.name)")
            #expect(item.expenses.map { Ledger.shares($0, baseCurrency: base) } == item.expected.shares, "\(item.name)")
            let totals = Ledger.totals(item.expenses, baseCurrency: base, memberIds: item.memberIds)
            #expect(totals.totalMinor == item.expected.totalMinor, "\(item.name)")
            #expect(nonZero(totals.paidByMember) == nonZero(item.expected.paid), "\(item.name)")
            #expect(nonZero(totals.consumedByMember) == nonZero(item.expected.consumed), "\(item.name)")
            #expect(nonZero(totals.balances) == nonZero(item.expected.balances), "\(item.name)")
            #expect(totals.transfers == item.expected.transfers, "\(item.name)")
            #expect(totals.perPersonMinor == item.expected.perPersonMinor, "\(item.name)")
            #expect(totals.byCategory == nonZero(item.expected.byCategory), "\(item.name)")
        }
    }
}

@Suite struct BreakdownProperties {
    @Test func everythingAddsUpToTheTotal() {
        for seed in 0..<3_000 {
            var random = Seeded(seed)
            let people = (0..<Int.random(in: 1..<7, using: &random)).map { "p\($0)" }
            let items = (0..<Int.random(in: 1..<12, using: &random)).map { index in
                ExpenseItem(
                    id: "\(index)", name: "x", amountMinor: .random(in: -2_000..<5_000, using: &random),
                    category: ["food", "other", "nope"].randomElement(using: &random),
                    participantIds: Array(people.shuffled(using: &random).prefix(Int.random(in: 0...3, using: &random))))
            }
            let foreign = Bool.random(using: &random)
            let expense = Expense(
                authorId: "p0", payerId: "p0", title: "x",
                amountMinor: .random(in: 1..<50_000, using: &random), currency: foreign ? "JPY" : "EUR",
                rateToBase: foreign ? "0.0061" : "1", day: "2026-10-09", participantIds: people, items: items)
            let totals = Ledger.totals([expense], baseCurrency: "EUR", memberIds: people)
            #expect(totals.consumedByMember.values.reduce(0, +) == totals.totalMinor, "seed \(seed)")
            #expect(totals.byCategory.values.reduce(0, +) == totals.totalMinor, "seed \(seed)")
            #expect(totals.balances.values.reduce(0, +) == 0, "seed \(seed)")
        }
    }

    @Test func readLinesAreCheckedAgainstTheTicket() {
        let text = "Cafe 2,40\nTostada 3,10\nDescuento -1,00\nTOTAL 4,50"
        let lines = ReceiptProposal.validatedLines(
            [
                .init(name: "Cafe", quantity: "2", amount: "2.40", category: "Food"),
                .init(name: "Tostada", amount: "9.99"),
                .init(name: "Descuento", amount: "-1.00"),
                .init(name: "Total", amount: "4.50"),
                .init(name: "  ", amount: "3.10"),
                .init(name: "TOTAL:", amount: "4.50"),
                .init(name: "** IVA 10% **", amount: "2.40"),
                .init(name: " - Subtotal. ", amount: "4.50"),
                .init(name: "(IVA)", amount: "2.40"),
                .init(name: "«Base imponible»:", amount: "4.50"),
            ], recognizedText: text, currency: "EUR")
        #expect(lines?.map(\.name) == ["Cafe", "Tostada", "Descuento"])
        #expect(lines?.map(\.amountMinor) == [240, 0, -100])
        #expect(lines?.first?.category == "food")
        #expect(ReceiptProposal.validatedLines([], recognizedText: text, currency: "EUR") == nil)
    }
}

@Suite struct WideIntegers {
    @Test func agreesWithSystemIntegers() {
        for seed in 0..<5_000 {
            var random = Seeded(seed)
            let a = Int64.random(in: -(1 << 62)..<(1 << 62), using: &random) >> Int.random(in: 0..<60, using: &random)
            let b = Int64.random(in: -(1 << 62)..<(1 << 62), using: &random) >> Int.random(in: 0..<60, using: &random)
            #expect((Wide(a) + Wide(b)).int64 == a + b, "seed \(seed)")
            #expect((Wide(a) - Wide(b)).int64 == a - b, "seed \(seed)")
            #expect((Wide(a) < Wide(b)) == (a < b), "seed \(seed)")
            let divisor = Int64.random(in: 1..<(1 << 40), using: &random)
            // A product far beyond 64 bits divides back to where it came from.
            let big = Wide(a) * Wide(b) * Wide(divisor) + Wide(divisor - 1)
            let (quotient, remainder) = big.floorDivided(by: Wide(divisor))
            #expect(quotient == Wide(a) * Wide(b), "seed \(seed)")
            #expect(remainder == Wide(divisor - 1), "seed \(seed)")
        }
    }

    @Test func manyPeopleDoNotOverflow() {
        let people = (100..<164).map { "p\($0)" }
        let items = (1...200).map { index in
            ExpenseItem(
                id: "\(index)", name: "x", amountMinor: Money.maxMinor / 200,
                participantIds: Array(people.prefix(index % 64 + 1)))
        }
        let expense = Expense(
            authorId: "p100", payerId: "p100", title: "x", amountMinor: Money.maxMinor, currency: "EUR",
            day: "2026-10-09", participantIds: people, items: items)
        let shares = Ledger.shares(expense, baseCurrency: "EUR")
        #expect(shares?.values.reduce(0, +) == Money.maxMinor)
        #expect(shares?.values.allSatisfy { $0 > 0 } == true)
    }
}
