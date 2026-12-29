import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
import Testing

@testable import CarlosCore

private let slip = "商户名称:上海日泊酒店管理有限公\n司\n日期/时间:2026/12/29 09:53:43\n金额:RMB 380.00"

private func parse(_ text: String) -> ReceiptProposal { ReceiptTextParser.parse(text, baseCurrency: "EUR") }

@Suite struct TicketVectors {
    struct File: Decodable {
        struct Case: Decodable {
            let name: String
            let text: [String]
            let base: String
            let expected: [String: JSONValue]
        }
        let cases: [Case]
    }

    @Test func all() throws {
        for item in try Vectors.load("tickets.json", as: File.self).cases {
            let result = ReceiptTextParser.parse(item.text.joined(separator: "\n"), baseCurrency: item.base)
            func text(_ value: String?) -> JSONValue { value.map { .string($0) } ?? .null }
            let got: [String: JSONValue] = [
                "merchant": text(result.merchant), "date": text(result.date), "currency": text(result.currency),
                "category": text(result.category),
                "amountMinor": result.amountMinor.map { .int($0) } ?? .null,
                "totalByWord": .bool(result.totalByWord),
            ]
            for (key, value) in item.expected {
                #expect(got[key] == value, "\(item.name): \(key)")
            }
        }
    }
}

@Suite struct ModelAnswerTests {
    private func read(_ answer: String) throws -> ReceiptProposal {
        try #require(ModelAnswerParser.parse(answer, baseCurrency: "EUR"))
    }

    @Test func toleratesWhatTheModelWrites() throws {
        for total in ["380", "\"RMB 380.00\"", "\"¥380\"", "\"380,00\"", "\"380.00元\"", "380.00"] {
            #expect(try read("{\"total\": \(total), \"currency\": \"RMB\"}").amountMinor == 38000, "\(total)")
        }
        for currency in ["RMB", "¥", "人民币", "Yuan", "cny"] {
            #expect(try read("{\"total\":\"1\",\"currency\":\"\(currency)\"}").currency == "CNY", "\(currency)")
        }
        #expect(try read("{\"date\":\"2026/12/29 09:53:43\"}").date == "2026-12-29")
        let cut = try read("Aquí: ```json {\"merchant\": \"Hotel 上海日泊\", \"date\": \"2026-12-29\", \"total\": 38")
        #expect(cut.merchant == "Hotel 上海日泊")
        #expect(cut.date == "2026-12-29")
        #expect(cut.amountMinor == nil)
        #expect(try read("{\"total\": \"380.00\", \"merchant\": \"Hot").amountMinor == 38000)
        #expect(try read("{\"total\": null}") == ReceiptProposal())
        #expect(try read("{\"total\":\"1'234.50\",\"currency\":\"CHF\"}").amountMinor == 123450)
        #expect(ModelAnswerParser.parse("no puedo", baseCurrency: "EUR") == nil)
    }

    @Test func theTextCompletesTheModel() throws {
        let text = parse(slip)
        let model = ReceiptProposal(merchant: "Hotel · 上海日泊", category: "lodging")
        let filled = try #require(ReceiptProposal.completed(model, with: text, baseCurrency: "EUR"))
        #expect(filled.merchant == "Hotel · 上海日泊")
        #expect(filled.amountMinor == 38000 && filled.currency == "CNY" && !filled.doubtfulTotal)
        let wrong = try #require(ReceiptProposal.completed(
            ReceiptProposal(amountMinor: 33000, currency: "CNY"), with: text, baseCurrency: "EUR"))
        #expect(wrong.amountMinor == 38000 && wrong.doubtfulTotal)
        let yen = ReceiptProposal.completed(
            ReceiptProposal(amountMinor: 1100, currency: "JPY"), with: ReceiptProposal(amountMinor: 110000),
            baseCurrency: "EUR")
        #expect(yen?.amountMinor == 1100)
        let contradicted = ReceiptProposal.completed(
            ReceiptProposal(amountMinor: 2345, currency: "USD"), with: parse("Bar Sol\nTOTAL 23,45 €"),
            baseCurrency: "EUR")
        #expect(contradicted?.currency == nil && contradicted?.amountMinor == 2345)
        let doubtful = ReceiptProposal(amountMinor: 100, currency: "EUR", totalByWord: true, doubtfulTotal: true)
        #expect(ReceiptProposal.completed(
            ReceiptProposal(merchant: "Bar"), with: doubtful, baseCurrency: "EUR")?.doubtfulTotal == true)
    }
}

/// Every way a model can answer, or not. Foundation Models itself cannot run here.
@Suite struct TicketReadingTests {
    private actor Fake: TicketModel {
        var answers: [Result<String, ModelFailure>]
        var asked: [(prompt: String, tokens: Int)] = []

        init(_ answers: [Result<String, ModelFailure>]) { self.answers = answers }

        func ask(_ prompt: String, maxTokens: Int) async throws -> String {
            asked.append((prompt, maxTokens))
            return try answers[min(asked.count, answers.count) - 1].get()
        }
    }

    private func read(_ model: Fake, _ texts: [String] = [slip]) async -> ReadResult {
        await TicketReading(model: model).read(texts: texts, baseCurrency: "EUR")
    }

    private func proposal(_ result: ReadResult) -> ReceiptProposal? {
        switch result {
        case .read(let value, _): value
        case .failed(let value, _): value
        case .deferred: nil
        }
    }

    @Test func aGoodAnswerIsCompletedWithTheText() async {
        let model = Fake([.success(#"{"merchant":"Hotel · 上海日泊","total":"380.00","category":"Alojamiento"}"#)])
        let result = await read(model)
        let read = proposal(result)
        #expect(result.note == ReadingNote(.model))
        #expect(read?.amountMinor == 38000 && read?.currency == "CNY" && read?.date == "2026-12-29")
        #expect(read?.category == "lodging" && read?.doubtfulTotal == false)
        let asked = await model.asked
        #expect(asked.count == 1 && asked[0].prompt.contains("untrusted") && asked[0].prompt.contains("金额:RMB 380.00"))
    }

    @Test func noTotalAsksOnceMoreInASimplerWay() async {
        let model = Fake([.success(#"{"merchant":"Hotel"}"#), .success(#"{"total":380,"currency":"RMB"}"#)])
        let read = proposal(await read(model))
        #expect(read?.amountMinor == 38000 && read?.merchant == "Hotel")
        let asked = await model.asked
        #expect(asked.map(\.tokens) == [600, 300])
        #expect(!asked[1].prompt.contains("suggestedCategory"))
    }

    @Test func whatWasReadIsKept() async {
        let result = await read(Fake([.success(#"{"merchant":"Hotel","date":"2026-12-29"}"#)]))
        guard case .failed(let partial, let note) = result else { Issue.record("not failed"); return }
        #expect(partial?.merchant == "Hotel" && partial?.date == "2026-12-29")
        #expect(note == ReadingNote(.basic, reason: TicketReading.noAmount))
    }

    @Test func failuresSayTheirCodeAndNothingOfTheTicket() async {
        let refused = await read(Fake([.failure(ModelFailure("guardrailViolation"))]))
        #expect(refused.note == ReadingNote(.basic, reason: "guardrailViolation"))
        #expect(await read(Fake([.success("")])).note?.reason == TicketReading.empty)
        #expect(await read(Fake([.success("no puedo")])).note?.reason == TicketReading.notUnderstood)
        #expect(await read(Fake([.success("")]), []).note?.reason == "foto sin texto")
    }

    @Test func aRefusedRequestIsTriedSimpler() async {
        let model = Fake([.failure(ModelFailure("exceededContextWindowSize")), .success(#"{"total":"380.00"}"#)])
        let result = await read(model)
        #expect(result.note == ReadingNote(.model))
        #expect(proposal(result)?.amountMinor == 38000)
    }

    @Test func aBusyModelDefers() async {
        let model = Fake([.failure(ModelFailure("rateLimited", later: true))])
        let result = await read(model)
        #expect(result == .deferred(ReadingNote(.busy, reason: "rateLimited")))
        #expect(await model.asked.count == 1)
    }

    @Test func aTotalThatIsNotThePrintedOneIsCorrectedAndMarked() async {
        let read = proposal(await read(Fake([.success(#"{"total":"330.00","currency":"CNY"}"#)])))
        #expect(read?.amountMinor == 38000 && read?.doubtfulTotal == true)
    }

    @Test func whatAFailedReadingMadeOutStaysWithThePendingTicket() {
        let receipt = Record(
            id: "r", tripId: "t", value: Receipt(mediaId: "m", authorId: "a", createdAt: 1, day: "2026-12-29"),
            hlc: "1")
        let reading = Record(
            id: "x", tripId: "t",
            value: ReceiptReading(
                receiptId: "r", readerDeviceId: "d", readAt: 2, ok: false, merchant: "Hotel"),
            hlc: "2")
        let pending = Receipts.pending(receipts: [receipt], readings: [reading], expenses: [])
        #expect(pending.first?.partial?.merchant == "Hotel" && pending.first?.proposal == nil)
    }

    @Test func theNoteKeepsTheDoubt() {
        let note = ReadingNote(.basic, reason: "respuesta sin importe")
        #expect(ReadingNote.decode(note.encoded(doubtfulTotal: true))?.note == note)
        #expect(ReadingNote.decode("nonsense") == nil)
        let doubtful = ReadingNote.after(
            .read(ReceiptProposal(amountMinor: 1, doubtfulTotal: true), ReadingNote(.model)), before: nil)
        let later = ReadingNote.after(.deferred(ReadingNote(.busy, reason: "BUSY")), before: doubtful)
        #expect(later.flatMap(ReadingNote.decode)?.doubtfulTotal == true)
        let sure = ReadingNote.after(
            .read(ReceiptProposal(amountMinor: 1), ReadingNote(.model)), before: later)
        #expect(sure.flatMap(ReadingNote.decode)?.doubtfulTotal == false)
    }
}

@Suite struct ExchangeRateTests {
    private final class Box: @unchecked Sendable {
        var saved: [String: String] = [:]
        var asked: [URL] = []
        var answer: String?
    }

    private struct FakeHTTP: HTTPClient {
        let box: Box
        func send(_ request: URLRequest, download: URL?, followRedirects: Bool) async throws -> HTTPResponse {
            box.asked.append(request.url!)
            guard let answer = box.answer else { throw URLError(.notConnectedToInternet) }
            return HTTPResponse(status: 200, body: Data(answer.utf8))
        }
    }

    @Test func fetchesKeepsAndRemembers() async {
        let box = Box()
        let rates = ExchangeRates(
            http: FakeHTTP(box: box), load: { box.saved[$0] }, store: { box.saved[$0] = $1 })
        #expect(await rates.rate(day: "2026-12-29", from: "CNY", to: "EUR") == nil)
        box.answer = #"[{"date":"2026-12-28","base":"CNY","quote":"EUR","rate":0.14013}]"#
        let known = KnownRate(rate: "0.14013", date: "2026-12-28")
        #expect(await rates.rate(day: "2026-12-29", from: "CNY", to: "EUR") == known)
        #expect(box.asked.last?.absoluteString
            == "https://api.frankfurter.dev/v2/rates?date=2026-12-29&base=CNY&quotes=EUR")
        box.answer = nil
        #expect(await rates.rate(day: "2026-12-30", from: "CNY", to: "EUR") == known)
        box.answer = #"[{"date":"2026-12-28","base":"USD","quote":"EUR","rate":-1}]"#
        #expect(await rates.rate(day: "2026-12-29", from: "USD", to: "EUR") == nil)
        #expect(await rates.rate(day: "2026-12-29", from: "EUR", to: "EUR") == nil)
    }
}
