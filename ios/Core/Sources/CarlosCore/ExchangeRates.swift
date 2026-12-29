import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// One unit of a currency in another, as published on `date`.
public struct KnownRate: Sendable, Equatable {
    public var rate: String
    public var date: String

    public init(rate: String, date: String) {
        self.rate = rate
        self.date = date
    }
}

/// Daily exchange rates from frankfurter.dev. Only the two currencies and the date are sent. The
/// last answer for each pair is kept, for when there is no network.
public struct ExchangeRates: Sendable {
    static let timeout: TimeInterval = 6
    static let maxBytes = 10_000

    let http: any HTTPClient
    let baseURL: String
    let load: @Sendable (String) -> String?
    let store: @Sendable (String, String) -> Void

    public init(
        http: any HTTPClient = URLSessionHTTP(), baseURL: String = "https://api.frankfurter.dev",
        load: @escaping @Sendable (String) -> String?, store: @escaping @Sendable (String, String) -> Void
    ) {
        self.http = http
        self.baseURL = baseURL
        self.load = load
        self.store = store
    }

    /// The rate of `day`, or the last one known for the pair, or nil.
    public func rate(day: String, from: String, to: String) async -> KnownRate? {
        guard Money.isCurrency(from), Money.isCurrency(to), from != to else { return nil }
        let pair = "\(from)/\(to)"
        guard let fetched = await fetch(day: day, from: from, to: to) else { return last(pair) }
        if last(pair).map({ fetched.date >= $0.date }) ?? true { store(pair, "\(fetched.date) \(fetched.rate)") }
        return fetched
    }

    private func last(_ pair: String) -> KnownRate? {
        let parts = load(pair)?.split(separator: " ").map(String.init) ?? []
        return parts.count == 2 ? KnownRate(rate: parts[1], date: parts[0]) : nil
    }

    private struct Row: Decodable {
        var date: String
        var base: String
        var quote: String
        var rate: Decimal
    }

    private func fetch(day: String, from: String, to: String) async -> KnownRate? {
        guard CalendarDay(day) != nil,
              let url = URL(string: "\(baseURL)/v2/rates?date=\(day)&base=\(from)&quotes=\(to)")
        else { return nil }
        var request = URLRequest(url: url)
        request.timeoutInterval = Self.timeout
        guard let response = try? await http.send(request, download: nil, followRedirects: false),
              (200..<300).contains(response.status),
              // An answer longer than this is not the one asked for.
              response.body.count <= Self.maxBytes,
              let rows = try? JSONDecoder().decode([Row].self, from: response.body),
              let row = rows.first(where: { $0.base == from && $0.quote == to }),
              CalendarDay(row.date) != nil, row.rate > 0, row.rate < 1_000_000_000,
              row.rate > Decimal(string: "0.000000001")!
        else { return nil }
        // As many figures as a stored rate may have.
        var value = row.rate
        var rounded = Decimal()
        let magnitude = Int(floor(log10(NSDecimalNumber(decimal: value).doubleValue)))
        NSDecimalRound(&rounded, &value, 9 - magnitude, .plain)
        return Money.parseRate(rounded.description).map { KnownRate(rate: $0, date: row.date) }
    }
}
