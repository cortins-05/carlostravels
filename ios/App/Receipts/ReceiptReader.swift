import CarlosCore
import Foundation
import FoundationModels
import Vision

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

/// The text written on a ticket. It works on every iPhone, with or without Apple Intelligence.
enum ReceiptOCR {
    /// What each recogniser sees, the one that knows the writing of the ticket first. Both are
    /// kept: nothing the Latin one reads is lost. Empty when nothing can be recognised.
    static func texts(_ image: URL) async -> [String] {
        let latin = await recognise(image, ["es-ES", "en-US", "fr-FR", "de-DE", "it-IT", "pt-BR"])
        let eastern = await recognise(image, ["zh-Hans", "zh-Hant", "ja-JP", "en-US"])
        return [latin, eastern].compactMap { $0 }.filter { !$0.isEmpty }
            .sorted { eastAsian($0) > eastAsian($1) }
    }

    private static func eastAsian(_ text: String) -> Int {
        text.filter { TicketText.hasCjk(String($0)) }.count
    }

    private static func recognise(_ image: URL, _ languages: [String]) async -> String? {
        var request = RecognizeTextRequest()
        request.recognitionLevel = .accurate
        // Correction turns codes and names into words.
        request.usesLanguageCorrection = false
        request.recognitionLanguages = languages.map { Locale.Language(identifier: $0) }
        guard let observations = try? await request.perform(on: image) else { return nil }
        return observations.compactMap { $0.topCandidates(1).first?.string }.joined(separator: "\n")
    }
}

/// The on-device model, with nothing about tickets in it.
private struct DeviceModel: TicketModel {
    func ask(_ prompt: String, maxTokens: Int) async throws -> String {
        do {
            let session = LanguageModelSession()
            return try await session.respond(
                to: prompt, options: GenerationOptions(temperature: 0, maximumResponseTokens: maxTokens)
            ).content
        } catch let error as LanguageModelSession.GenerationError {
            // Short technical names, which say nothing of the ticket.
            switch error {
            case .assetsUnavailable: throw ModelFailure("assetsUnavailable", later: true)
            case .rateLimited: throw ModelFailure("rateLimited", later: true)
            case .concurrentRequests: throw ModelFailure("concurrentRequests", later: true)
            case .exceededContextWindowSize: throw ModelFailure("exceededContextWindowSize")
            case .guardrailViolation: throw ModelFailure("guardrailViolation")
            case .unsupportedLanguageOrLocale: throw ModelFailure("unsupportedLanguageOrLocale")
            case .decodingFailure: throw ModelFailure("decodingFailure")
            default: throw ModelFailure("generationError")
            }
        } catch is CancellationError {
            throw ModelFailure("cancelled", later: true)
        }
    }
}

/// Text recognition followed by the on-device model. The model is only on phones with Apple
/// Intelligence; the others fill the form from the text and leave tickets for another phone.
enum ReceiptReader {
    static var isAvailable: Bool { SystemLanguageModel.default.isAvailable }

    static func read(_ image: URL, baseCurrency: String, categories: Categories) async -> ReadResult {
        guard isAvailable else { return .deferred(nil) }
        let texts = await ReceiptOCR.texts(image)
        let result = await TicketReading(model: DeviceModel())
            .read(texts: texts, baseCurrency: baseCurrency, categories: categories)
        guard case .read(var proposal, let note) = result else { return result }
        proposal.items = await lines(
            texts[0], currency: proposal.currency ?? baseCurrency, categories: categories)
        return .read(proposal, note)
    }

    /// Asked apart, with a fresh context and a bounded answer: whatever goes wrong here, the
    /// total already read is kept.
    private static func lines(_ text: String, currency: String, categories: Categories) async -> [ExpenseItem]? {
        do {
            let session = LanguageModelSession(instructions: """
                You list the items of a shop or restaurant receipt from its OCR text. Copy only what \
                is written, in any language; RMB and yuan mean CNY. A card payment slip has no \
                purchases: then list nothing. Never add up amounts and never invent a line.
                """)
            // The items follow the header; what does not fit stays in the total.
            let names = categories.active.map(\.value.name).joined(separator: ", ")
            let answer = try await session.respond(
                to: "Categories: \(names)\nReceipt text:\n\(text.prefix(1800))", generating: GeneratedLines.self,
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
