import Foundation

/// A regular expression of ICU, which has the look-behind that the Swift ones lack.
struct Pattern: @unchecked Sendable {
    let regex: NSRegularExpression

    init(_ pattern: String) {
        // The patterns are literals of this file: a wrong one is a programming error.
        regex = try! NSRegularExpression(pattern: pattern)
    }

    func matches(_ text: String) -> [NSTextCheckingResult] {
        regex.matches(in: text, range: NSRange(location: 0, length: text.utf16.count))
    }

    func first(_ text: String) -> NSTextCheckingResult? {
        regex.firstMatch(in: text, range: NSRange(location: 0, length: text.utf16.count))
    }

    func found(in text: String) -> Bool { first(text) != nil }

    func replacing(_ text: String, with template: String) -> String {
        regex.stringByReplacingMatches(
            in: text, range: NSRange(location: 0, length: text.utf16.count), withTemplate: template)
    }
}

extension NSTextCheckingResult {
    func group(_ index: Int, of text: String) -> String? {
        let range = self.range(at: index)
        return range.location == NSNotFound ? nil : (text as NSString).substring(with: range)
    }
}

/// Reading what tickets say, in the languages and layouts of a trip.
public enum TicketText {
    /// Full-width digits, letters and punctuation become the plain ones, and ￥ becomes ¥.
    public static func normalise(_ text: String) -> String {
        text.precomposedStringWithCompatibilityMapping.replacingOccurrences(of: "\r\n", with: "\n")
    }

    static func isCjk(_ scalar: Unicode.Scalar) -> Bool {
        (0x4E00...0x9FFF).contains(scalar.value) || (0x3040...0x30FF).contains(scalar.value)
    }

    public static func hasCjk(_ text: String) -> Bool { text.unicodeScalars.contains(where: isCjk) }

    private static let mark = "¤"

    /// Currency codes recognised wherever they stand. ALL and TRY are also words.
    private static let codes = [
        "EUR", "USD", "GBP", "CHF", "JPY", "MAD", "CNY", "HKD", "MOP", "TWD", "KRW", "THB", "SGD", "MYR", "VND",
        "IDR", "PHP", "INR", "AED", "SAR", "QAR", "EGP", "TND", "ZAR", "AUD", "NZD", "CAD", "MXN", "BRL", "ARS",
        "CLP", "COP", "PEN", "SEK", "NOK", "DKK", "ISK", "PLN", "CZK", "HUF", "RON", "BGN", "RSD", "ILS", "JOD",
    ]

    /// How each currency is written, the longer spellings first: "HK$" is not "$", "日元" is not "元".
    private static let spellings: [(Pattern, String?)] = ([
        ("HK\\$|港元|港币|港幣", "HKD"),
        ("US\\$|美元", "USD"),
        ("NT\\$|台币|台幣|新台币", "TWD"),
        ("S\\$", "SGD"),
        ("R\\$", "BRL"),
        ("澳门元|澳門元|MOP\\$", "MOP"),
        ("日元|日圆|円", "JPY"),
        ("欧元|歐元|€|(?<![A-Z])EUROS?(?![A-Z])", "EUR"),
        ("人民币|人民幣|(?<![A-Z])RMB(?![A-Z])|(?<![A-Z])YUAN(?![A-Z])", "CNY"),
        ("£", "GBP"),
        ("(?<![A-Z])(?:SFR|FR\\.)", "CHF"),
        ("₩|원", "KRW"),
        ("₫", "VND"),
        ("฿", "THB"),
        ("₹", "INR"),
        ("₺", "TRY"),
        ("(?<![A-Z])ZŁ", "PLN"),
        ("(?<![A-Z])KČ", "CZK"),
        ("(?<![A-Z])YEN(?![A-Z])", "JPY"),
        // "元" alone is a yuan; 块 is how it is said.
        ("元|块", "CNY"),
        // Signs that several currencies share: a mark, but not a decision.
        ("¥", nil),
        ("\\$", nil),
    ] as [(String, String?)]).map { (Pattern($0.0), $0.1) }
        + codes.map { (Pattern("(?<![A-Z])\($0)(?![A-Z])"), Optional($0)) }

    private static let chineseClues = Pattern("金额|合计|总计|发票|商户|收银|小票|签购单|付款|应付|实付|酒店|有限公司")
    private static let japaneseClues = Pattern("[\\u3040-\\u30FF]|合計|税込|領収|様")

    /// The line with every currency sign replaced by one mark, and the currencies it named.
    private static func marked(_ line: String) -> (String, Set<String>) {
        var rest = line.uppercased()
        var found: Set<String> = []
        for (pattern, code) in spellings where pattern.found(in: rest) {
            if let code { found.insert(code) }
            rest = pattern.replacing(rest, with: " \(mark) ")
        }
        return (rest, found)
    }

    /// Which currency the ¥ of a text stands for, when the rest of it tells.
    private static func yen(_ text: String) -> String? {
        if japaneseClues.found(in: text) { return chineseClues.found(in: text) ? nil : "JPY" }
        return chineseClues.found(in: text) ? "CNY" : nil
    }

    static func lines(_ text: String) -> [String] {
        text.split(omittingEmptySubsequences: false, whereSeparator: \.isNewline).map(String.init)
    }

    /// The currencies named in `text`; `¥` counts only when something says which it is.
    public static func currencies(_ text: String) -> Set<String> {
        let plain = normalise(text)
        var named: Set<String> = []
        for line in lines(plain) { named.formUnion(marked(line).1) }
        if plain.contains("¥"), !named.contains("CNY"), !named.contains("JPY"), let code = yen(plain) {
            named.insert(code)
        }
        return named
    }

    /// A currency as someone, or a model, names it: "RMB", "¥", "人民币", "Yuan", "eur".
    public static func currencyCode(_ written: String, context: String = "") -> String? {
        let plain = normalise(written).trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        if plain == "¥" { return yen(normalise(context)) ?? "CNY" }
        let named = currencies(plain)
        if named.count == 1 { return named.first }
        return plain.utf16.count == 3 && Money.isCurrency(plain) ? plain : nil
    }

    private static let dates = Pattern(
        #"(?<!\d)\d{4}\s?[年/.\-]\s?\d{1,2}\s?[月/.\-]\s?\d{1,2}\s?日?|(?<!\d)\d{1,2}[/.\-]\d{1,2}[/.\-](?:\d{4}|\d{2})(?!\d)"#)
    private static let times = Pattern(#"(?<!\d)\d{1,2}:\d{2}(?::\d{2})?"#)

    /// A figure, standing by itself: not part of a code, a masked card or a longer number.
    private static let figure = Pattern(
        #"(?<![A-Z0-9*#.,]|\d['’])(\d{1,3}(?:[., '’]\d{3})+(?:[.,]\d{1,2})?|\d+(?:[.,]\d{1,2})?)(?![A-Z0-9*#%]|[.,'’]\d)"#)
    private static let decimals = Pattern(#"[.,](\d{1,2})$"#)

    /// An amount found on a line: its digits with a point, and whether a currency sign touches it.
    public struct Figure: Sendable, Hashable {
        public var plain: String
        public var withMark: Bool
        public var withDecimals: Bool

        public func minor(_ currency: String) -> Int64? {
            var text = plain
            // "380.00" of a currency without decimals is 380.
            if Money.decimals(currency) == 0 {
                for zeros in [".00", ".0"] where text.hasSuffix(zeros) {
                    text = String(text.dropLast(zeros.count))
                    break
                }
            }
            return Money.parse(text.replacingOccurrences(of: ".", with: ","), currency: currency)
        }
    }

    public static func figures(_ line: String) -> [Figure] {
        let rest = marked(normalise(line)).0
        let clean = times.replacing(dates.replacing(rest, with: " | "), with: " | ")
        let all = clean as NSString
        return figure.matches(clean).compactMap { match -> Figure? in
            let written = all.substring(with: match.range(at: 1))
            let cents = decimals.first(written)?.group(1, of: written)
            let whole = (cents.map { String(written.dropLast($0.count + 1)) } ?? written)
                .filter { $0.isASCII && $0.isNumber }
            // Longer than any price: an identifier.
            if whole.count > 9 { return nil }
            // "000123" is the number of a slip.
            if cents == nil && whole.count > 1 && whole.hasPrefix("0") { return nil }
            var before = all.substring(to: match.range.location)
            while let last = before.last, " -:.".contains(last) { before.removeLast() }
            let after = all.substring(from: match.range.location + match.range.length)
                .drop(while: \.isWhitespace)
            return Figure(
                plain: cents.map { "\(whole).\($0)" } ?? whole,
                withMark: before.hasSuffix(mark) || after.hasPrefix(mark), withDecimals: cents != nil)
        }
    }

    static func validDate(_ year: Int, _ month: Int, _ day: Int) -> String? {
        guard (2000...2100).contains(year) else { return nil }
        let text = String(format: "%04d-%02d-%02d", year, month, day)
        return CalendarDay(text)?.text
    }

    private static let yearFirst = Pattern(#"(?<!\d)(\d{4})\s?[年/.\-]\s?(\d{1,2})\s?[月/.\-]\s?(\d{1,2})(?!\d)"#)
    private static let dayFirst = Pattern(#"(?<![\d.])(\d{1,2})[/.\-](\d{1,2})[/.\-](\d{4}|\d{2})(?![\d.])"#)

    /// Every date written in `line`.
    public static func dates(in line: String) -> [String] {
        let plain = normalise(line)
        func numbers(_ match: NSTextCheckingResult) -> [Int] {
            (1...3).map { Int(match.group($0, of: plain) ?? "") ?? -1 }
        }
        return yearFirst.matches(plain).compactMap { match in
            let n = numbers(match)
            return validDate(n[0], n[1], n[2])
        } + dayFirst.matches(plain).compactMap { match in
            let n = numbers(match)
            return validDate(n[2] < 100 && n[2] >= 0 ? 2000 + n[2] : n[2], n[1], n[0])
        }
    }
}

/// Rules over recognised text: what fills a ticket by hand, and the check on what the model says.
/// When two candidates disagree the field is left empty.
public enum ReceiptTextParser {
    /// The words that stand next to what was paid; those of `strong` win over those of `weak`.
    private static let strong = Pattern(
        "实付|实收|应付|应收|支付金额|消费金额|交易金额|GRAND TOTAL|TOTAL PAID|TOTAL A PAGAR|A PAGAR|AMOUNT DUE|NET [AÀ] PAYER|ZU ZAHLEN|お会計|ご請求")
    private static let weak = Pattern(
        #"金额|金額|合计|合計|总计|總計|总额|\bTOTALE?\b|\bIMPORTE\b|\bAMOUNT\b|\bSALE\b|\bMONTANT\b|\bSUMME\b|\bBETRAG\b|\bGESAMT\b|\bTTC\b"#)
    private static let notTheTotal = Pattern(
        #"SUB\s?-?TOTAL|SOUS.?TOTAL|小计|小計|\bBASE\b|\bIVA\b|\bTVA\b|MWST|\bVAT\b|\bTAX\b|税额|税金|CAMBIO|CHANGE|找零|找回|EFECTIVO|\bCASH\b|"#
            + #"ENTREGAD|PROPINA|\bTIP\b|DESCUENTO|DISCOUNT|优惠|折扣|数量|件数|\bITEMS?\b|ARTICULOS|ARTÍCULOS"#)
    private static let header = Pattern(
        #"FACTURA|TICKET|SIMPLIFICADA|RECIBO|RECEIPT|\bNIF\b|\bCIF\b|BIENVENID|WELCOME|COPIA|\bCOPY\b|签购单|发票|小票|收据|存根|持卡人|商户|终端|欢迎"#)

    /// Who handles the payment is not who was paid.
    private static let processors = Pattern(
        #"FUIOU|富友|UNIONPAY|银联|ALIPAY|支付宝|WECHAT|微信|REDSYS|SUMUP|STRIPE|ADYEN|PAYPAL|WORLDPAY|INGENICO|VERIFONE|"#
            + #"LAKALA|拉卡拉|通联|随行付|MASTERCARD|MASTER CARD|\bVISA\b|MAESTRO|\bDEBIT\b|\bCREDIT\b|支付"#)
    private static let merchantLabel = Pattern(#"(?:商户名称|商户名|商家名称|门店名称|店名|MERCHANT NAME|MERCHANT)\s*[:\s]?\s*"#)

    private static let categories: [(String, Pattern)] = [
        ("food", Pattern("RESTAURANTE?|\\bBAR\\b|CAF[EÉ]|PASTEL|MARISQUER|PIZZ|TABERNA|CERVECER|PANADER|BRASSERIE|BISTRO|TRATTORIA|餐|饭|咖啡|面馆|火锅|小吃|茶馆|食堂")),
        ("lodging", Pattern("HOTEL|HOSTAL|APARTAMENTO|ALOJAMIENTO|HOSTEL|酒店|宾馆|旅馆|民宿|客栈")),
        ("transport", Pattern("\\bTAXI\\b|\\bMETRO\\b|\\bTREN\\b|RENFE|AUTOB[UÚ]S|PARKING|APARCAMIENTO|GASOLIN|PEAJE|COMBOIOS|出租车|的士|地铁|铁路|高铁|停车|加油")),
        ("activities", Pattern("MUSEO|MUSEUM|ENTRADA|PALACIO|PAL[AÁ]CIO|CASTILLO|门票|景区|博物馆")),
        ("shopping", Pattern("SUPERMERCADO|MERCADONA|SOUVENIR|TIENDA|超市|商店|商场|便利店")),
    ]

    public static func parse(_ text: String, baseCurrency: String) -> ReceiptProposal {
        let lines = TicketText.lines(TicketText.normalise(text))
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        let upper = lines.map { $0.uppercased() }
        let named = TicketText.currencies(lines.joinToString())
        let single = named.count == 1 ? named.first : nil
        let total = total(upper, currency: single ?? baseCurrency)
        // With two currencies on the ticket, the one written on the line of the total.
        var currency = single
        if currency == nil, let line = total?.line {
            let there = TicketText.currencies(line)
            if there.count == 1 { currency = there.first }
        }
        let merchant = merchant(lines)
        let dates = Set(lines.flatMap(TicketText.dates(in:)))
        return ReceiptProposal(
            merchant: merchant, date: dates.count == 1 ? dates.first : nil, amountMinor: total?.minor,
            currency: currency,
            category: category(merchant.map { [$0.uppercased()] } ?? []) ?? category(upper),
            totalByWord: total?.byWord == true)
    }

    private static func category(_ lines: [String]) -> String? {
        let found = categories.filter { entry in lines.contains { entry.1.found(in: $0) } }
        return found.count == 1 ? found[0].0 : nil
    }

    private struct Total {
        var minor: Int64
        var line: String
        var byWord: Bool
    }

    /// The only amount among the candidates, or none when they differ.
    private static func only(_ candidates: [Total]) -> Total? {
        Set(candidates.map(\.minor)).count == 1 ? candidates[0] : nil
    }

    private static func total(_ upper: [String], currency: String) -> Total? {
        func written(_ figure: TicketText.Figure) -> Int64? {
            figure.minor(currency).flatMap { $0 > 0 ? $0 : nil }
        }
        func single(_ figures: [TicketText.Figure]) -> TicketText.Figure? {
            figures.count == 1 ? figures[0] : nil
        }
        for words in [strong, weak] {
            let candidates = upper.indices.compactMap { index -> Total? in
                let line = upper[index]
                guard words.found(in: line), !notTheTotal.found(in: line) else { return nil }
                // A whole number counts after a total word, as in "合计 35".
                let figures = TicketText.figures(line)
                var found = (figures.last { $0.withDecimals || $0.withMark } ?? single(figures))
                    .map { ($0, line) }
                // Columns often come out of the recognition as separate lines.
                if found == nil, index + 1 < upper.count, !notTheTotal.found(in: upper[index + 1]) {
                    let next = upper[index + 1]
                    found = single(TicketText.figures(next).filter { $0.withDecimals || $0.withMark })
                        .map { ($0, next) }
                }
                guard let (figure, source) = found, let minor = written(figure) else { return nil }
                return Total(minor: minor, line: source, byWord: true)
            }
            if !candidates.isEmpty { return only(candidates) }
        }
        // No total word: the only amount with a currency sign.
        return only(upper.filter { !notTheTotal.found(in: $0) }.flatMap { line in
            TicketText.figures(line).filter(\.withMark).compactMap { figure in
                written(figure).map { Total(minor: $0, line: line, byWord: false) }
            }
        })
    }

    private static func digits(_ text: String) -> Int {
        text.unicodeScalars.filter { $0.properties.generalCategory == .decimalNumber }.count
    }

    private static func letters(_ text: String) -> Int { text.filter(\.isLetter).count }

    private static func named(_ line: String) -> Bool {
        letters(line) >= (TicketText.hasCjk(line) ? 2 : 3) && digits(line) < 3
            && !processors.found(in: line.uppercased())
    }

    private static func merchant(_ lines: [String]) -> String? {
        for (index, line) in lines.enumerated() {
            let upper = line.uppercased()
            guard let label = merchantLabel.first(upper) else { continue }
            var next = index + 1
            let start = min(label.range.location + label.range.length, line.utf16.count)
            var name = (line as NSString).substring(from: start)
                .trimmingCharacters(in: CharacterSet(charactersIn: " :"))
            if name.isEmpty {
                name = next < lines.count ? lines[next] : ""
                next += 1
            }
            // A long name goes on in the next line, which has no label of its own.
            if next < lines.count {
                let rest = lines[next]
                if TicketText.hasCjk(name), TicketText.hasCjk(rest), rest.count <= 8, !rest.contains(":"),
                   digits(rest) == 0, !header.found(in: rest) {
                    name += rest
                } else if TicketText.hasCjk(name), name.hasSuffix("公"), rest.hasPrefix("司") {
                    name += rest
                }
            }
            if letters(name) >= 2, !processors.found(in: name.uppercased()) { return String(name.prefix(80)) }
        }
        return lines.prefix(4).first { line in
            let upper = line.uppercased()
            return named(line) && !header.found(in: upper) && !strong.found(in: upper)
                && !weak.found(in: upper) && !line.contains(":")
        }.map { String($0.prefix(80)) }
    }
}

private extension Array where Element == String {
    func joinToString() -> String { joined(separator: "\n") }
}

/// Turns the model's answer into a proposal, discarding anything that does not validate. An answer
/// with text around it, or cut short, keeps every field that is complete.
public enum ModelAnswerParser {
    private static let keys = ["merchant", "date", "total", "currency", "category", "suggestedCategory"]

    public static func parse(
        _ answer: String, baseCurrency: String, categories: Categories = Categories(), ticketText: String = ""
    ) -> ReceiptProposal? {
        guard let start = answer.firstIndex(of: "{") else { return nil }
        let json = String(answer[start...])
        // Field by field, only those that are closed: half a number is another number.
        var values: [String: String] = [:]
        for key in keys {
            let pattern = Pattern("\"\(key)\"\\s*:\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|-?[0-9.]+(?=\\s*[,}\\n]))")
            guard let literal = pattern.first(json)?.group(1, of: json) else { continue }
            if literal.hasPrefix("\"") {
                if let decoded = try? JSONDecoder().decode(String.self, from: Data(literal.utf8)) {
                    values[key] = decoded
                }
            } else {
                values[key] = literal
            }
        }
        if values.isEmpty, !whole(json) { return nil }
        func text(_ key: String) -> String? {
            guard let value = values[key]?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !value.isEmpty, value.lowercased() != "null" else { return nil }
            return value
        }

        let written = text("total")
        var currency = text("currency").flatMap { TicketText.currencyCode($0, context: ticketText) }
        // "RMB 380.00" says it too.
        if currency == nil, let written {
            let named = TicketText.currencies(written)
            if named.count == 1 { currency = named.first }
        }
        var amount: Int64?
        if let written, !written.trimmingCharacters(in: .whitespaces).hasPrefix("-") {
            let figures = TicketText.figures(written)
            if figures.count == 1 {
                amount = figures[0].minor(currency ?? baseCurrency).flatMap { $0 > 0 ? $0 : nil }
            }
        }
        let dates = Set(text("date").map(TicketText.dates(in:)) ?? [])
        return ReceiptProposal(
            merchant: text("merchant").map { String($0.prefix(80)) }, date: dates.count == 1 ? dates.first : nil,
            amountMinor: amount, currency: currency, category: categories.id(for: text("category")),
            suggestedCategory: text("suggestedCategory").flatMap(Categories.clean))
    }

    /// An object that is complete, even if it says nothing.
    private static func whole(_ json: String) -> Bool {
        guard let end = json.lastIndex(of: "}") else { return false }
        return (try? JSONSerialization.jsonObject(with: Data(json[...end].utf8))) is [String: Any]
    }
}

extension ReceiptProposal {
    /// What the model said, completed with what the rules find in the text of the ticket. When the
    /// totals disagree, the one printed next to a total word wins and is marked for review. When
    /// the currencies do, it is left to be chosen.
    public static func completed(
        _ model: ReceiptProposal?, with text: ReceiptProposal?, baseCurrency: String
    ) -> ReceiptProposal? {
        guard let model else { return text }
        guard let text else { return model }
        let contradicted = model.currency != nil && text.currency != nil && model.currency != text.currency
        let currency = contradicted ? nil : model.currency ?? text.currency
        // Each amount was counted with the decimals of its own currency, or of the base one.
        func amount(_ of: ReceiptProposal) -> Int64? {
            guard var value = of.amountMinor else { return nil }
            let change = Money.decimals(currency ?? baseCurrency) - Money.decimals(of.currency ?? baseCurrency)
            for step in 0..<abs(change) {
                if change > 0 {
                    value *= 10
                } else {
                    // Half up, decided by the first digit that is dropped.
                    value = step == abs(change) - 1 ? (value + 5) / 10 : value / 10
                }
            }
            return value
        }
        let mine = amount(model)
        let printed = amount(text)
        let disagree = mine != nil && printed != nil && mine != printed && text.totalByWord
        var result = model
        result.merchant = model.merchant ?? text.merchant
        result.date = model.date ?? text.date
        result.amountMinor = disagree ? printed : mine ?? printed
        result.currency = currency
        result.category = model.category ?? (model.suggestedCategory == nil ? text.category : nil)
        result.totalByWord = text.totalByWord && (mine == nil || disagree || mine == printed)
        result.doubtfulTotal = disagree || model.doubtfulTotal || (mine == nil && text.doubtfulTotal)
        return result
    }
}
