import Foundation

/// Money is always a whole number of minor units. The decimals come from this ISO 4217 table,
/// not from the platform, so that every phone agrees.
public enum Money {
    private static let zeroDecimals: Set<String> = [
        "BIF", "CLP", "DJF", "GNF", "ISK", "JPY", "KMF", "KRW", "PYG", "RWF",
        "UGX", "UYI", "VND", "VUV", "XAF", "XOF", "XPF",
    ]
    private static let threeDecimals: Set<String> = ["BHD", "IQD", "JOD", "KWD", "LYD", "OMR", "TND"]
    private static let fourDecimals: Set<String> = ["CLF", "UYW"]
    public static let maxMinor: Int64 = 1_000_000_000_000_000

    public static func decimals(_ currency: String) -> Int {
        if zeroDecimals.contains(currency) { return 0 }
        if threeDecimals.contains(currency) { return 3 }
        if fourDecimals.contains(currency) { return 4 }
        return 2
    }

    public static func isCurrency(_ code: String) -> Bool {
        code.utf8.count == 3 && Locale.Currency.isoCurrencies.contains { $0.identifier == code }
    }

    /// An unsigned decimal number as digits and number of decimal places.
    private struct Exact {
        var digits: Int128
        var scale: Int

        /// Accepts "123", "123.", ".5" and "123.45". Trailing zeros of the fraction are dropped.
        init?(_ text: String) {
            let parts = text.split(separator: ".", omittingEmptySubsequences: false)
            guard parts.count <= 2 else { return nil }
            let whole = parts[0]
            var fraction = parts.count == 2 ? parts[1] : ""
            guard !whole.isEmpty || !fraction.isEmpty,
                  whole.utf8.allSatisfy({ $0 >= 48 && $0 <= 57 }),
                  fraction.utf8.allSatisfy({ $0 >= 48 && $0 <= 57 })
            else { return nil }
            while fraction.last == "0" { fraction = fraction.dropLast() }
            let joined = String((String(whole) + String(fraction)).drop(while: { $0 == "0" }))
            // 32 digits still leave room in Int128 for the decimals of any currency.
            guard joined.count <= 32, fraction.count <= 32, let value = Int128(joined.isEmpty ? "0" : joined)
            else { return nil }
            digits = value
            scale = fraction.count
        }
    }

    /// Longest rate text that is read at all, the same on both platforms.
    private static let maxRateLength = 32

    private static func power(_ exponent: Int) -> Int128 {
        var result: Int128 = 1
        for _ in 0..<exponent { result *= 10 }
        return result
    }

    /// Parses what a person types: "12,50", "12.50" or "1.234,56". Nil when the text is not a
    /// non negative amount that fits the currency.
    public static func parse(_ text: String, currency: String) -> Int64? {
        let decimals = decimals(currency)
        var clean = text.filter { !$0.isWhitespace }
        guard !clean.isEmpty,
              clean.allSatisfy({ $0 == "," || $0 == "." || ($0.isASCII && $0.isNumber) })
        else { return nil }
        let lastComma = clean.lastIndex(of: ",")
        let lastDot = clean.lastIndex(of: ".")
        if let lastComma, let lastDot {
            let decimal: Character = lastComma > lastDot ? "," : "."
            let grouping: Character = decimal == "," ? "." : ","
            // One decimal mark, and thousands in threes: "1.2.3,4" is a typing mistake.
            let parts = clean.split(separator: decimal, omittingEmptySubsequences: false)
            guard parts.count == 2, !parts[1].contains(grouping),
                  looksGrouped(String(parts[0]), by: grouping)
            else { return nil }
            clean.removeAll { $0 == grouping }
            clean = String(clean.map { $0 == decimal ? "." : $0 })
        } else if lastComma != nil {
            clean = String(clean.map { $0 == "," ? "." : $0 })
        } else if lastDot != nil, decimals != 3, looksGrouped(clean, by: ".") {
            // "1.234" is one thousand two hundred and thirty four for a two decimal currency.
            clean.removeAll { $0 == "." }
        }
        guard let value = Exact(clean), value.scale <= decimals else { return nil }
        let minor = value.digits * power(decimals - value.scale)
        guard minor <= Int128(maxMinor) else { return nil }
        return Int64(minor)
    }

    private static func looksGrouped(_ text: String, by separator: Character) -> Bool {
        let groups = text.split(separator: separator, omittingEmptySubsequences: false)
        guard groups.count > 1, (1...3).contains(groups[0].count), groups[0].first != "0" else { return false }
        return groups.dropFirst().allSatisfy { $0.count == 3 }
    }

    /// Normalises an exchange rate typed by a person into the form stored in `rateToBase`.
    public static func parseRate(_ text: String) -> String? {
        let clean = text.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: ".")
        // At most 12 decimals and 18 digits in all.
        guard clean.utf8.count <= maxRateLength, let value = Exact(clean), value.digits > 0,
              value.scale <= 12, String(value.digits).count <= 18
        else { return nil }
        return plain(value.digits, scale: value.scale, separator: ".")
    }

    /// Converts to minor units of the base currency, rounding half up. Nil when the rate is not
    /// a positive decimal or the result does not fit.
    public static func toBase(
        amountMinor: Int64, currency: String, rateToBase: String, baseCurrency: String
    ) -> Int64? {
        if currency == baseCurrency { return amountMinor }
        guard rateToBase.utf8.count <= maxRateLength, let rate = Exact(rateToBase), rate.digits > 0
        else { return nil }
        // Full width: a long rate times a large amount does not fit in 128 bits.
        let product = UInt128(amountMinor.magnitude)
            .multipliedFullWidth(by: UInt128(rate.digits * power(decimals(baseCurrency))))
        let divisor = UInt128(power(rate.scale + decimals(currency)))
        guard product.high < divisor else { return nil }
        let (quotient, remainder) = divisor.dividingFullWidth(product)
        let roundUp: UInt128 = remainder >= divisor - remainder ? 1 : 0
        guard quotient <= UInt128(Int64.max) - roundUp else { return nil }
        let result = Int64(quotient + roundUp)
        return amountMinor < 0 ? -result : result
    }

    private static func plain(_ digits: Int128, scale: Int, separator: String) -> String {
        var text = String(digits.magnitude)
        if scale > 0 {
            if text.count <= scale { text = String(repeating: "0", count: scale + 1 - text.count) + text }
            text.insert(contentsOf: separator, at: text.index(text.endIndex, offsetBy: -scale))
        }
        return digits < 0 ? "-" + text : text
    }

    /// Plain number for an input field: "12,50".
    public static func input(_ amountMinor: Int64, currency: String) -> String {
        plain(Int128(amountMinor), scale: decimals(currency), separator: ",")
    }

    /// Spanish style without symbol: "902,40", "12.345,00" (four digits are not grouped).
    public static func formatNumber(_ amountMinor: Int64, currency: String) -> String {
        let scale = decimals(currency)
        let text = plain(Int128(amountMinor.magnitude), scale: scale, separator: ",")
        let parts = text.split(separator: ",", omittingEmptySubsequences: false)
        var whole = String(parts[0])
        if whole.count > 4 {
            var index = whole.count - 3
            while index > 0 {
                whole.insert(".", at: whole.index(whole.startIndex, offsetBy: index))
                index -= 3
            }
        }
        let fraction = parts.count > 1 ? "," + parts[1] : ""
        return (amountMinor < 0 ? "-" : "") + whole + fraction
    }

    public static func format(_ amountMinor: Int64, currency: String) -> String {
        let symbol = switch currency {
        case "EUR": "€"
        case "GBP": "£"
        case "USD": "US$"
        default: currency
        }
        return formatNumber(amountMinor, currency: currency) + "\u{00a0}" + symbol
    }
}
