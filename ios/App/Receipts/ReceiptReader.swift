import CarlosCore
import Foundation
import FoundationModels
import Vision

enum ReadResult: Sendable {
    case read(ReceiptProposal)
    /// The reader looked at the ticket and could not make it out. Counts as an attempt.
    case failed(ReceiptProposal?)
    /// The model is not ready right now. Does not count.
    case deferred
}

@Generable
struct GeneratedReceipt {
    @Guide(description: "Name of the shop or restaurant, or nil")
    var merchant: String?
    @Guide(description: "Date as YYYY-MM-DD, or nil")
    var date: String?
    @Guide(description: "Final amount paid with a dot for decimals and no thousands separator, or nil")
    var total: String?
    @Guide(description: "ISO 4217 currency code, or nil")
    var currency: String?
    @Guide(description: "Exactly one of the listed categories, or nil")
    var category: String?
    @Guide(description: "Only when no listed category fits: a short new category name in Spanish; otherwise nil")
    var suggestedCategory: String?
}

@Generable
struct GeneratedLine {
    @Guide(description: "What was bought, as written")
    var name: String
    @Guide(description: "Quantity, or nil")
    var quantity: String?
    @Guide(description: "Total of the line with a dot for decimals, negative for discounts, or nil")
    var amount: String?
    @Guide(description: "Exactly one of the listed categories, or nil")
    var category: String?
    @Guide(description: "Only when no listed category fits: a short new category name in Spanish; otherwise nil")
    var suggestedCategory: String?
}

@Generable
struct GeneratedLines {
    @Guide(description: "Items bought, in order, without totals, taxes or payment lines", .maximumCount(40))
    var lines: [GeneratedLine]
}

/// Vision document recognition followed by the on-device model. Only on phones with Apple
/// Intelligence; the others leave tickets for another phone.
enum ReceiptReader {
    static var isAvailable: Bool { SystemLanguageModel.default.isAvailable }

    static func read(_ image: URL, baseCurrency: String, categories: Categories) async -> ReadResult {
        guard isAvailable else { return .deferred }
        do {
            let observations = try await RecognizeDocumentsRequest().perform(on: image)
            let text = observations.map { $0.document.text.transcript }.joined(separator: "\n")
            guard !text.isEmpty else { return .failed(nil) }
            let session = LanguageModelSession(instructions: """
                You read shop and restaurant receipts from their OCR text. Copy only what is written. \
                Use nil for anything you cannot read with certainty. Never guess.
                """)
            // The on-device context is small: the header and the totals are what matter.
            let excerpt = text.count > 3500 ? String(text.prefix(1500)) + "\n" + String(text.suffix(2000)) : text
            // Names, not ids: the ids of the own categories mean nothing to the model.
            let names = categories.active.map(\.value.name).joined(separator: ", ")
            let answer = try await session.respond(
                to: "Categories: \(names)\nReceipt text:\n\(excerpt)", generating: GeneratedReceipt.self,
                options: GenerationOptions(temperature: 0)
            ).content
            var proposal = ReceiptProposal.validated(
                merchant: answer.merchant, date: answer.date, total: answer.total,
                currency: answer.currency, category: answer.category,
                recognizedText: text, baseCurrency: baseCurrency,
                suggestedCategory: answer.suggestedCategory, categories: categories)
            guard proposal.ok else { return .failed(proposal) }
            proposal.items = await lines(
                text, currency: proposal.currency ?? baseCurrency, categories: categories)
            return .read(proposal)
        } catch is CancellationError {
            return .deferred
        } catch let error as LanguageModelSession.GenerationError {
            switch error {
            case .assetsUnavailable, .rateLimited, .concurrentRequests: return .deferred
            default: return .failed(nil)
            }
        } catch {
            return .failed(nil)
        }
    }

    /// Asked apart, with a fresh context and a bounded answer: whatever goes wrong here, the
    /// total already read is kept.
    private static func lines(_ text: String, currency: String, categories: Categories) async -> [ExpenseItem]? {
        do {
            let session = LanguageModelSession(instructions: """
                You list the items of a shop or restaurant receipt from its OCR text. Copy only what \
                is written. Never add up amounts and never invent a line.
                """)
            // The items follow the header; what does not fit stays in the total.
            let names = categories.active.map(\.value.name).joined(separator: ", ")
            let answer = try await session.respond(
                to: "Categories: \(names)\nReceipt text:\n\(text.prefix(3000))", generating: GeneratedLines.self,
                options: GenerationOptions(temperature: 0, maximumResponseTokens: 1800)
            ).content
            return ReceiptProposal.validatedLines(
                answer.lines.map {
                    ReceiptProposal.ReadLine(
                        name: $0.name, quantity: $0.quantity, amount: $0.amount, category: $0.category,
                        suggestedCategory: $0.suggestedCategory)
                },
                recognizedText: text, currency: currency, categories: categories)
        } catch {
            return nil
        }
    }
}
