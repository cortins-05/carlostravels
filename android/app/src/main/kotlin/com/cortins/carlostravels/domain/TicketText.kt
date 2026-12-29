package com.cortins.carlostravels.domain

import java.text.Normalizer
import java.time.DateTimeException
import java.time.LocalDate

/** Reading what tickets say, in the languages and layouts of a trip. */
object TicketText {
    /** Full-width digits, letters and punctuation become the plain ones, and ￥ becomes ¥. */
    fun normalise(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)

    fun hasCjk(text: String): Boolean = text.any { it in '一'..'鿿' || it in '぀'..'ヿ' }

    private const val MARK = "¤"

    /** Currency codes recognised wherever they stand. ALL and TRY are also words. */
    private val codes = listOf(
        "EUR", "USD", "GBP", "CHF", "JPY", "MAD", "CNY", "HKD", "MOP", "TWD", "KRW", "THB", "SGD", "MYR", "VND",
        "IDR", "PHP", "INR", "AED", "SAR", "QAR", "EGP", "TND", "ZAR", "AUD", "NZD", "CAD", "MXN", "BRL", "ARS",
        "CLP", "COP", "PEN", "SEK", "NOK", "DKK", "ISK", "PLN", "CZK", "HUF", "RON", "BGN", "RSD", "ILS", "JOD",
    )

    /** How each currency is written, the longer spellings first: "HK$" is not "$", "日元" is not "元". */
    private val spellings: List<Pair<Regex, String?>> = listOf(
        "HK\\$|港元|港币|港幣" to "HKD",
        "US\\$|美元" to "USD",
        "NT\\$|台币|台幣|新台币" to "TWD",
        "S\\$" to "SGD",
        "R\\$" to "BRL",
        "澳门元|澳門元|MOP\\$" to "MOP",
        "日元|日圆|円" to "JPY",
        "欧元|歐元|€|(?<![A-Z])EUROS?(?![A-Z])" to "EUR",
        "人民币|人民幣|(?<![A-Z])RMB(?![A-Z])|(?<![A-Z])YUAN(?![A-Z])" to "CNY",
        "£" to "GBP",
        "(?<![A-Z])(?:SFR|FR\\.)" to "CHF",
        "₩|원" to "KRW",
        "₫" to "VND",
        "฿" to "THB",
        "₹" to "INR",
        "₺" to "TRY",
        "(?<![A-Z])ZŁ" to "PLN",
        "(?<![A-Z])KČ" to "CZK",
        "(?<![A-Z])YEN(?![A-Z])" to "JPY",
        // "元" alone is a yuan; 块 is how it is said.
        "元|块" to "CNY",
        // Signs that several currencies share: a mark, but not a decision.
        "¥" to null,
        "\\$" to null,
    ).map { (pattern, code) -> Regex(pattern) to code } +
        codes.map { Regex("(?<![A-Z])$it(?![A-Z])") to it }

    private val chineseClues = Regex("金额|合计|总计|发票|发票|商户|收银|小票|签购单|付款|应付|实付|酒店|有限公司")
    private val japaneseClues = Regex("""[぀-ヿ]|合計|税込|領収|様""")

    /** The line with every currency sign replaced by one mark, and the currencies it named. */
    private fun marked(line: String): Pair<String, Set<String>> {
        var rest = line.uppercase()
        val found = mutableSetOf<String>()
        for ((pattern, code) in spellings) {
            if (!pattern.containsMatchIn(rest)) continue
            if (code != null) found += code
            rest = pattern.replace(rest, " $MARK ")
        }
        return rest to found
    }

    /** Which currency the ¥ of a text stands for, when the rest of it tells. */
    private fun yen(text: String): String? = when {
        japaneseClues.containsMatchIn(text) -> "JPY".takeUnless { chineseClues.containsMatchIn(text) }
        chineseClues.containsMatchIn(text) -> "CNY"
        else -> null
    }

    /** The currencies named in [text]; `¥` counts only when something says which it is. */
    fun currencies(text: String): Set<String> {
        val plain = normalise(text)
        val named = plain.lines().flatMapTo(mutableSetOf()) { marked(it).second }
        if ('¥' in plain && "CNY" !in named && "JPY" !in named) yen(plain)?.let { named += it }
        return named
    }

    /** A currency as someone, or a model, names it: "RMB", "¥", "人民币", "Yuan", "eur". */
    fun currencyCode(written: String, context: String = ""): String? {
        val plain = normalise(written).trim().uppercase()
        if (plain == "¥") return yen(normalise(context)) ?: "CNY"
        currencies(plain).singleOrNull()?.let { return it }
        return plain.takeIf { it.length == 3 && Money.isCurrency(it) }
    }

    private val dates = Regex("""(?<!\d)\d{4}\s?[年/.\-]\s?\d{1,2}\s?[月/.\-]\s?\d{1,2}\s?日?|(?<!\d)\d{1,2}[/.\-]\d{1,2}[/.\-](?:\d{4}|\d{2})(?!\d)""")
    private val times = Regex("""(?<!\d)\d{1,2}:\d{2}(?::\d{2})?""")

    /** A figure, standing by itself: not part of a code, a masked card or a longer number. */
    private val figure = Regex(
        """(?<![A-Z0-9*#.,]|\d['’])(\d{1,3}(?:[., '’]\d{3})+(?:[.,]\d{1,2})?|\d+(?:[.,]\d{1,2})?)(?![A-Z0-9*#%]|[.,'’]\d)""",
    )
    private val decimals = Regex("""[.,](\d{1,2})$""")

    /** An amount found on a line: its digits with a point, and whether a currency sign touches it. */
    data class Figure(val plain: String, val withMark: Boolean, val withDecimals: Boolean) {
        fun minor(currency: String): Long? {
            // "380.00" of a currency without decimals is 380.
            val text = if (Money.decimals(currency) == 0) plain.removeSuffix(".00").removeSuffix(".0") else plain
            return Money.parse(text.replace('.', ','), currency)
        }
    }

    fun figures(line: String): List<Figure> {
        val (rest, _) = marked(normalise(line))
        val clean = times.replace(dates.replace(rest, " | "), " | ")
        return figure.findAll(clean).mapNotNull { match ->
            val written = match.groupValues[1]
            val cents = decimals.find(written)?.groupValues?.get(1)
            val whole = (if (cents != null) written.dropLast(cents.length + 1) else written).filter(Char::isDigit)
            // Longer than any price: an identifier.
            if (whole.length > 9) return@mapNotNull null
            // "000123" is the number of a slip.
            if (cents == null && whole.length > 1 && whole.startsWith("0")) return@mapNotNull null
            val before = clean.substring(0, match.range.first).trimEnd(' ', '-', ':', '.')
            val after = clean.substring(match.range.last + 1).trimStart()
            Figure(
                if (cents != null) "$whole.$cents" else whole,
                before.endsWith(MARK) || after.startsWith(MARK),
                cents != null,
            )
        }.toList()
    }

    fun validDate(year: Int, month: Int, day: Int): String? = try {
        LocalDate.of(year, month, day).takeIf { year in 2000..2100 }?.toString()
    } catch (_: DateTimeException) {
        null
    }

    private val yearFirst = Regex("""(?<!\d)(\d{4})\s?[年/.\-]\s?(\d{1,2})\s?[月/.\-]\s?(\d{1,2})(?!\d)""")
    private val dayFirst = Regex("""(?<![\d.])(\d{1,2})[/.\-](\d{1,2})[/.\-](\d{4}|\d{2})(?![\d.])""")

    /** Every date written in [line]. */
    fun datesIn(line: String): List<String> {
        val plain = normalise(line)
        return yearFirst.findAll(plain).mapNotNull {
            val (y, m, d) = it.destructured
            validDate(y.toInt(), m.toInt(), d.toInt())
        }.toList() + dayFirst.findAll(plain).mapNotNull {
            val (d, m, y) = it.destructured
            val year = y.toInt().let { value -> if (value < 100) 2000 + value else value }
            validDate(year, m.toInt(), d.toInt())
        }.toList()
    }
}

/**
 * Rules over OCR text: a starting point for filling a ticket by hand, and the check on what the
 * model says. When two candidates disagree the field is left empty.
 */
object OcrReceiptParser {
    /** The words that stand next to what was paid; those of [strong] win over those of [weak]. */
    private val strong = Regex(
        """实付|实收|应付|应收|支付金额|消费金额|交易金额|GRAND TOTAL|TOTAL PAID|TOTAL A PAGAR|A PAGAR|AMOUNT DUE|NET [AÀ] PAYER|ZU ZAHLEN|お会計|ご請求""",
    )
    private val weak = Regex(
        """金额|金額|合计|合計|总计|總計|总额|\bTOTALE?\b|\bIMPORTE\b|\bAMOUNT\b|\bSALE\b|\bMONTANT\b|\bSUMME\b|\bBETRAG\b|\bGESAMT\b|\bTTC\b""",
    )
    private val notTheTotal = Regex(
        """SUB\s?-?TOTAL|SOUS.?TOTAL|小计|小計|\bBASE\b|\bIVA\b|\bTVA\b|MWST|\bVAT\b|\bTAX\b|税额|税金|CAMBIO|CHANGE|找零|找回|EFECTIVO|\bCASH\b|""" +
            """ENTREGAD|PROPINA|\bTIP\b|DESCUENTO|DISCOUNT|优惠|折扣|数量|件数|\bITEMS?\b|ARTICULOS|ARTÍCULOS""",
    )
    private val header = Regex(
        """FACTURA|TICKET|SIMPLIFICADA|RECIBO|RECEIPT|\bNIF\b|\bCIF\b|BIENVENID|WELCOME|COPIA|\bCOPY\b|签购单|发票|小票|收据|存根|持卡人|商户|终端|欢迎""",
    )

    /** Who handles the payment is not who was paid. */
    private val processors = Regex(
        """FUIOU|富友|UNIONPAY|银联|ALIPAY|支付宝|WECHAT|微信|REDSYS|SUMUP|STRIPE|ADYEN|PAYPAL|WORLDPAY|INGENICO|VERIFONE|""" +
            """LAKALA|拉卡拉|通联|随行付|MASTERCARD|MASTER CARD|\bVISA\b|MAESTRO|\bDEBIT\b|\bCREDIT\b|支付""",
    )
    private val merchantLabel = Regex("""(?:商户名称|商户名|商家名称|门店名称|店名|MERCHANT NAME|MERCHANT)\s*[:\s]?\s*""")

    private val categories = mapOf(
        Category.FOOD to Regex("""RESTAURANTE?|\bBAR\b|CAF[EÉ]|PASTEL|MARISQUER|PIZZ|TABERNA|CERVECER|PANADER|BRASSERIE|BISTRO|TRATTORIA|餐|饭|咖啡|面馆|火锅|小吃|茶馆|食堂"""),
        Category.LODGING to Regex("""HOTEL|HOSTAL|APARTAMENTO|ALOJAMIENTO|HOSTEL|酒店|宾馆|旅馆|民宿|客栈"""),
        Category.TRANSPORT to Regex("""\bTAXI\b|\bMETRO\b|\bTREN\b|RENFE|AUTOB[UÚ]S|PARKING|APARCAMIENTO|GASOLIN|PEAJE|COMBOIOS|出租车|的士|地铁|铁路|高铁|停车|加油"""),
        Category.ACTIVITIES to Regex("""MUSEO|MUSEUM|ENTRADA|PALACIO|PAL[AÁ]CIO|CASTILLO|门票|景区|博物馆"""),
        Category.SHOPPING to Regex("""SUPERMERCADO|MERCADONA|SOUVENIR|TIENDA|超市|商店|商场|便利店"""),
    )

    fun parse(text: String, baseCurrency: String): ReceiptProposal {
        val lines = TicketText.normalise(text).lines().map { it.trim() }.filter { it.isNotEmpty() }
        val upper = lines.map { it.uppercase() }
        val named = TicketText.currencies(lines.joinToString("\n"))
        val total = total(upper, named.singleOrNull() ?: baseCurrency)
        // With two currencies on the ticket, the one written on the line of the total.
        val currency = named.singleOrNull() ?: total?.line?.let { TicketText.currencies(it).singleOrNull() }
        val merchant = merchant(lines)
        return ReceiptProposal(
            merchant = merchant,
            date = lines.flatMap(TicketText::datesIn).distinct().singleOrNull(),
            amountMinor = total?.minor,
            currency = currency,
            category = category(listOfNotNull(merchant?.uppercase())) ?: category(upper),
            totalByWord = total?.byWord == true,
        )
    }

    private fun category(lines: List<String>): String? =
        categories.filterValues { pattern -> lines.any(pattern::containsMatchIn) }.keys.singleOrNull()

    private class Total(val minor: Long, val line: String, val byWord: Boolean)

    private fun total(upper: List<String>, currency: String): Total? {
        fun written(figure: TicketText.Figure) = figure.minor(currency)?.takeIf { it > 0 }
        for (words in listOf(strong, weak)) {
            val candidates = upper.indices.mapNotNull { index ->
                val line = upper[index]
                if (!words.containsMatchIn(line) || notTheTotal.containsMatchIn(line)) return@mapNotNull null
                // A whole number counts after a total word, as in "合计 35".
                val here = TicketText.figures(line).lastOrNull { it.withDecimals || it.withMark }
                    ?: TicketText.figures(line).singleOrNull()
                // Columns often come out of OCR as separate lines.
                val (figure, source) = here?.let { it to line }
                    ?: upper.getOrNull(index + 1)?.takeUnless(notTheTotal::containsMatchIn)?.let { next ->
                        TicketText.figures(next).singleOrNull { it.withDecimals || it.withMark }?.let { it to next }
                    } ?: return@mapNotNull null
                written(figure)?.let { Total(it, source, byWord = true) }
            }
            if (candidates.isNotEmpty()) return candidates.distinctBy { it.minor }.singleOrNull()
        }
        // No total word: the only amount with a currency sign.
        return upper.filterNot(notTheTotal::containsMatchIn)
            .flatMap { line -> TicketText.figures(line).filter { it.withMark }.mapNotNull { f -> written(f)?.let { Total(it, line, false) } } }
            .distinctBy { it.minor }.singleOrNull()
    }

    private fun named(line: String): Boolean {
        val letters = line.count(Char::isLetter)
        val enough = if (TicketText.hasCjk(line)) letters >= 2 else letters >= 3
        return enough && line.count(Char::isDigit) < 3 && !processors.containsMatchIn(line.uppercase())
    }

    private fun merchant(lines: List<String>): String? {
        lines.forEachIndexed { index, line ->
            val label = merchantLabel.find(line.uppercase()) ?: return@forEachIndexed
            var next = index + 1
            var name = line.substring(minOf(label.range.last + 1, line.length)).trim(' ', ':')
            if (name.isEmpty()) name = lines.getOrNull(next++).orEmpty()
            // A long name goes on in the next line, which has no label of its own.
            val rest = lines.getOrNull(next)
            if (rest != null && TicketText.hasCjk(name) && TicketText.hasCjk(rest) && rest.length <= 8 &&
                ':' !in rest && rest.none(Char::isDigit) && !header.containsMatchIn(rest)
            ) {
                name += rest
            } else if (rest != null && TicketText.hasCjk(name) && name.endsWith("公") && rest.startsWith("司")) {
                name += rest
            }
            if (name.count(Char::isLetter) >= 2 && !processors.containsMatchIn(name.uppercase())) return name.take(80)
        }
        return lines.take(4).firstOrNull { line ->
            val upper = line.uppercase()
            named(line) && !header.containsMatchIn(upper) && !strong.containsMatchIn(upper) &&
                !weak.containsMatchIn(upper) && ':' !in line
        }?.take(80)
    }
}
