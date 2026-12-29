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
    @Guide(description: "One of food, transport, lodging, activities, shopping, other; or nil")
    var category: String?
}

/// Vision document recognition followed by the on-device model. Only on phones with Apple
/// Intelligence; the others leave tickets for another phone.
enum ReceiptReader {
    static var isAvailable: Bool { SystemLanguageModel.default.isAvailable }

    static func read(_ image: URL, baseCurrency: String) async -> ReadResult {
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
            let answer = try await session.respond(
                to: "Receipt text:\n\(excerpt)", generating: GeneratedReceipt.self,
                options: GenerationOptions(temperature: 0)
            ).content
            let proposal = ReceiptProposal.validated(
                merchant: answer.merchant, date: answer.date, total: answer.total,
                currency: answer.currency, category: answer.category,
                recognizedText: text, baseCurrency: baseCurrency)
            return proposal.ok ? .read(proposal) : .failed(proposal)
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
}
