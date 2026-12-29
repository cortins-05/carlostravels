import Foundation
import Testing

@testable import CarlosCore

/// Runs the platform neutral vectors of docs/vectores, the same ones Android must pass.
enum Vectors {
    static let directory: URL = {
        var url = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { url.deleteLastPathComponent() }
        return url.appendingPathComponent("docs/vectores", isDirectory: true)
    }()

    static func load<T: Decodable>(_ name: String, as type: T.Type) throws -> T {
        try JSONDecoder().decode(type, from: Data(contentsOf: directory.appendingPathComponent(name)))
    }
}

@Suite struct HLCVectors {
    struct File: Decodable {
        struct Format: Decodable { let millis: Int64; let counter: Int; let deviceId: String; let text: String }
        struct Step: Decodable { let tick: Int64?; let observe: String?; let expect: String? }
        struct Clock: Decodable { let name: String; let deviceId: String; let steps: [Step] }
        let format: [Format]
        let invalid: [String]
        let ascending: [String]
        struct Ahead: Decodable { let text: String; let now: Int64; let tooFar: Bool }
        let clock: [Clock]
        let ahead: [Ahead]
    }

    @Test func all() throws {
        let file = try Vectors.load("hlc.json", as: File.self)
        for item in file.format {
            let hlc = HLC(millis: item.millis, counter: item.counter, deviceId: item.deviceId)
            #expect(hlc.encoded == item.text)
            #expect(HLC(item.text) == hlc)
        }
        for text in file.invalid { #expect(HLC(text) == nil, "\(text)") }
        #expect(file.ascending.compactMap(HLC.init).shuffled().sorted().map(\.encoded) == file.ascending)
        for item in file.ahead {
            #expect(HLC(item.text)?.isTooFarAhead(now: item.now) == item.tooFar, "\(item.text)")
        }
        for item in file.clock {
            var clock = HLCClock(deviceId: item.deviceId)
            for step in item.steps {
                if let seen = step.observe { clock.observe(seen) }
                if let now = step.tick { #expect(clock.tick(now: now) == step.expect, "\(item.name)") }
            }
        }
    }
}

@Suite struct MergeVectors {
    struct File: Decodable {
        struct Expected: Decodable {
            let entity: String
            let entityId: String
            let hlc: String
            let deleted: Bool
            let data: [String: JSONValue]
        }
        struct Case: Decodable { let name: String; let events: [Event]; let expected: [Expected] }
        struct Batch: Decodable { let name: String; let json: String; let result: String; let events: Int? }
        let cases: [Case]
        let batches: [Batch]
    }

    @Test func merge() throws {
        let file = try Vectors.load("merge.json", as: File.self)
        var generator = SystemRandomNumberGenerator()
        for item in file.cases {
            for _ in 0..<40 {
                var events = item.events.shuffled(using: &generator)
                events += events.shuffled(using: &generator)
                let state = Merge.applyAll([:], events)
                #expect(state.count == item.expected.count, "\(item.name)")
                for expected in item.expected {
                    let actual = state[EntityKey(expected.entity, expected.entityId)]
                    #expect(actual?.hlc == expected.hlc, "\(item.name)")
                    #expect(actual?.deleted == expected.deleted, "\(item.name)")
                    #expect(actual?.data == expected.data, "\(item.name)")
                }
            }
        }
    }

    @Test func batches() throws {
        for item in try Vectors.load("merge.json", as: File.self).batches {
            switch EventCodec.decode(Data(item.json.utf8)) {
            case .ok(let batch):
                #expect(item.result == "ok", "\(item.name)")
                #expect(batch.events.count == item.events, "\(item.name)")
                let again = EventCodec.decode(try EventCodec.encode(batch))
                #expect(again == .ok(batch), "\(item.name)")
            case .needsUpdate: #expect(item.result == "needsUpdate", "\(item.name)")
            case .invalid: #expect(item.result == "invalid", "\(item.name)")
            }
        }
    }
}

@Suite struct MoneyVectors {
    struct File: Decodable {
        struct Decimals: Decodable { let currency: String; let decimals: Int }
        struct Parse: Decodable { let text: String; let currency: String; let minor: Int64? }
        struct Rate: Decodable { let text: String; let value: String? }
        struct Convert: Decodable {
            let amountMinor: Int64
            let currency: String
            let rateToBase: String
            let baseCurrency: String
            let expected: Int64
        }
        struct Split: Decodable { let totalMinor: Int64; let participantIds: [String]; let expected: [String: Int64] }
        let decimals: [Decimals]
        let parse: [Parse]
        let rate: [Rate]
        let convert: [Convert]
        let split: [Split]
    }

    @Test func all() throws {
        let file = try Vectors.load("money.json", as: File.self)
        for item in file.decimals { #expect(Money.decimals(item.currency) == item.decimals, "\(item.currency)") }
        for item in file.parse {
            #expect(Money.parse(item.text, currency: item.currency) == item.minor, "\(item.text) \(item.currency)")
        }
        for item in file.rate { #expect(Money.parseRate(item.text) == item.value, "\(item.text)") }
        for item in file.convert {
            let actual = Money.toBase(
                amountMinor: item.amountMinor, currency: item.currency, rateToBase: item.rateToBase,
                baseCurrency: item.baseCurrency)
            #expect(actual == item.expected, "\(item.amountMinor) \(item.currency) x \(item.rateToBase)")
        }
        for item in file.split {
            #expect(Ledger.split(item.totalMinor, among: item.participantIds) == item.expected)
        }
    }
}

@Suite struct SettlementVectors {
    struct File: Decodable {
        struct Expected: Decodable {
            let totalMinor: Int64
            let paid: [String: Int64]
            let balances: [String: Int64]
            let transfers: [Transfer]
            let perPersonMinor: Int64?
        }
        struct Case: Decodable {
            let name: String
            let baseCurrency: String
            let memberIds: [String]
            let expenses: [Expense]
            let expected: Expected
        }
        let cases: [Case]
    }

    @Test func all() throws {
        for item in try Vectors.load("settlement.json", as: File.self).cases {
            let totals = Ledger.totals(item.expenses, baseCurrency: item.baseCurrency, memberIds: item.memberIds)
            #expect(totals.totalMinor == item.expected.totalMinor, "\(item.name)")
            #expect(totals.paidByMember == item.expected.paid, "\(item.name)")
            #expect(totals.balances.filter { $0.value != 0 } == item.expected.balances.filter { $0.value != 0 }, "\(item.name)")
            #expect(totals.balances.values.reduce(0, +) == 0, "\(item.name)")
            #expect(totals.transfers == item.expected.transfers, "\(item.name)")
            #expect(totals.perPersonMinor == item.expected.perPersonMinor, "\(item.name)")
        }
    }
}

@Suite struct ReceiptVectors {
    struct File: Decodable {
        struct Item<T: Decodable>: Decodable { let id: String; let hlc: String?; let data: T }
        struct Expected: Decodable { let receiptId: String; let state: String; let proposalReadingId: String? }
        struct Case: Decodable {
            let name: String
            let receipts: [Item<Receipt>]
            let readings: [Item<ReceiptReading>]
            let expenses: [Item<Expense>]
            let deviceId: String
            let expected: [Expected]
            let next: String?
            let duplicatedMediaIds: [String]
        }
        let cases: [Case]
    }

    @Test func all() throws {
        for item in try Vectors.load("receipts.json", as: File.self).cases {
            let receipts = item.receipts.map { Record(id: $0.id, tripId: "t", value: $0.data) }
            let readings = item.readings.map { Record(id: $0.id, tripId: "t", value: $0.data, hlc: $0.hlc ?? "") }
            let expenses = item.expenses.map { Record(id: $0.id, tripId: "t", value: $0.data) }
            let pending = Receipts.pending(receipts: receipts.shuffled(), readings: readings.shuffled(), expenses: expenses)
            #expect(pending.map(\.id) == item.expected.map(\.receiptId), "\(item.name)")
            #expect(pending.map(\.state.rawValue) == item.expected.map(\.state), "\(item.name)")
            #expect(pending.map(\.proposalId) == item.expected.map(\.proposalReadingId), "\(item.name)")
            let next = Receipts.nextToRead(pending: pending, readings: readings, deviceId: item.deviceId)
            #expect(next?.id == item.next, "\(item.name)")
            #expect(Receipts.duplicatedConfirmations(expenses) == Set(item.duplicatedMediaIds), "\(item.name)")
        }
    }
}
