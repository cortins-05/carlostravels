package com.cortins.carlostravels.domain

import java.time.DateTimeException
import java.time.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** What a reader could make out of a ticket. Anything doubtful stays null. */
data class ReceiptProposal(
    val merchant: String? = null,
    val date: String? = null,
    /** Minor units of [currency], or of the trip's base currency when no currency was seen. */
    val amountMinor: Long? = null,
    val currency: String? = null,
    val category: String? = null,
    val suggestedCategory: String? = null,
    /** Lines of the ticket, read in a second request; empty when there are none. */
    val items: List<ReceiptItem> = emptyList(),
) {
    /** A reading is only useful, and only marked ok, when it found the total. */
    val ok: Boolean get() = amountMinor != null
}

/** How a line of the model's answer says that no category fits. */
const val NEW_PREFIX = "new:"

/** The model is given names; the six are also understood by their ids. */
private fun CategorySet.named(answer: String): String? =
    answer.lowercase().takeIf { it in active } ?: match(answer)

/** Turns the model's answer into a proposal, discarding anything that does not validate. */
object ModelAnswerParser {
    fun parse(answer: String, baseCurrency: String, categories: CategorySet = CategorySet()): ReceiptProposal? {
        val start = answer.indexOf('{')
        val end = answer.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val json: JsonObject = try {
            EventCodec.json.parseToJsonElement(answer.substring(start, end + 1)).jsonObject
        } catch (_: IllegalArgumentException) {
            return null
        }
        fun text(key: String): String? = (json[key] as? JsonPrimitive)?.contentOrNull
            ?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

        val currency = text("currency")?.uppercase()?.takeIf(Money::isCurrency)
        val amount = text("total")
            ?.let { Money.parse(it, currency ?: baseCurrency) }
            ?.takeIf { it > 0 }
        val date = text("date")?.let {
            try {
                LocalDate.parse(it).takeIf { day -> day.year in 2000..2100 }?.toString()
            } catch (_: DateTimeException) {
                null
            }
        }
        return ReceiptProposal(
            merchant = text("merchant")?.take(80),
            date = date,
            amountMinor = amount,
            currency = currency,
            category = text("category")?.let(categories::named),
            suggestedCategory = text("suggestedCategory")?.let(Category::clean),
        )
    }
}

/**
 * Rules over OCR text, offered as a starting point when a person fills a ticket by hand.
 * When two candidates disagree the field is left empty.
 */
object OcrReceiptParser {
    private val amountRegex = Regex("""(?<![\d.,])(\d{1,3}(?:[.\s]\d{3})*|\d+)[.,](\d{2})(?![\d.,%])""")
    private val totalKeyword = Regex("""\b(TOTAL|IMPORTE|A PAGAR|AMOUNT DUE|MONTANT|SUMME)\b""")
    private val notTheTotal = Regex("""SUB\s?-?TOTAL|BASE|\bIVA\b|CAMBIO|EFECTIVO|ENTREGAD|PROPINA|DESCUENTO|\bTAX\b""")
    private val dayFirst = Regex("""(?<!\d)(\d{1,2})[/.\-](\d{1,2})[/.\-](\d{4}|\d{2})(?!\d)""")
    private val yearFirst = Regex("""(?<!\d)(\d{4})[/\-](\d{2})[/\-](\d{2})(?!\d)""")
    private val header = Regex("""FACTURA|TICKET|SIMPLIFICADA|RECIBO|RECEIPT|\bNIF\b|\bCIF\b|BIENVENID|COPIA""")

    private val categories = mapOf(
        Category.FOOD to Regex("""RESTAURANTE?|\bBAR\b|CAF[EÉ]|PASTEL|MARISQUER|PIZZ|TABERNA|CERVECER|PANADER"""),
        Category.LODGING to Regex("""HOTEL|HOSTAL|APARTAMENTO|ALOJAMIENTO|HOSTEL"""),
        Category.TRANSPORT to Regex("""\bTAXI\b|\bMETRO\b|\bTREN\b|RENFE|AUTOB[UÚ]S|PARKING|APARCAMIENTO|GASOLIN|PEAJE|COMBOIOS"""),
        Category.ACTIVITIES to Regex("""MUSEO|ENTRADA|PALACIO|PAL[AÁ]CIO|CASTILLO"""),
        Category.SHOPPING to Regex("""SUPERMERCADO|MERCADONA|SOUVENIR|TIENDA"""),
    )

    fun parse(text: String, baseCurrency: String): ReceiptProposal {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val upper = lines.map { it.uppercase() }
        val currency = currency(upper.joinToString("\n"))
        return ReceiptProposal(
            merchant = merchant(lines),
            date = date(lines),
            amountMinor = total(upper, currency ?: baseCurrency),
            currency = currency,
            category = categories.filterValues { pattern -> upper.any(pattern::containsMatchIn) }
                .keys.singleOrNull(),
        )
    }

    private fun amounts(line: String, currency: String): List<Long> =
        amountRegex.findAll(line).mapNotNull {
            val whole = it.groupValues[1].filter(Char::isDigit)
            Money.parse("$whole,${it.groupValues[2]}".removeSuffix(",00"), currency)
        }.toList()

    private fun total(upper: List<String>, currency: String): Long? {
        val candidates = upper.indices.mapNotNull { index ->
            val line = upper[index]
            if (!totalKeyword.containsMatchIn(line) || notTheTotal.containsMatchIn(line)) return@mapNotNull null
            amounts(line, currency).lastOrNull()
                // Columns often come out of OCR as separate lines.
                ?: upper.getOrNull(index + 1)?.takeUnless(notTheTotal::containsMatchIn)
                    ?.let { amounts(it, currency).singleOrNull() }
        }
        return candidates.distinct().singleOrNull()?.takeIf { it > 0 }
    }

    private fun date(lines: List<String>): String? {
        val found = lines.flatMap { line ->
            yearFirst.findAll(line).mapNotNull {
                val (y, m, d) = it.destructured
                validDate(y.toInt(), m.toInt(), d.toInt())
            }.toList() + dayFirst.findAll(line).mapNotNull {
                val (d, m, y) = it.destructured
                val year = y.toInt().let { value -> if (value < 100) 2000 + value else value }
                validDate(year, m.toInt(), d.toInt())
            }.toList()
        }
        return found.distinct().singleOrNull()
    }

    private fun validDate(year: Int, month: Int, day: Int): String? = try {
        LocalDate.of(year, month, day).takeIf { year in 2000..2100 }?.toString()
    } catch (_: DateTimeException) {
        null
    }

    private fun currency(upper: String): String? {
        val found = mutableSetOf<String>()
        if ('€' in upper || Regex("""\bEUR(OS)?\b""").containsMatchIn(upper)) found += "EUR"
        if ('£' in upper || Regex("""\bGBP\b""").containsMatchIn(upper)) found += "GBP"
        for (code in listOf("USD", "CHF", "JPY", "MAD")) if (Regex("""\b$code\b""").containsMatchIn(upper)) found += code
        return found.singleOrNull()
    }

    private fun merchant(lines: List<String>): String? = lines.take(4).firstOrNull { line ->
        line.count(Char::isLetter) >= 3 && line.count(Char::isDigit) < 3 &&
            !header.containsMatchIn(line.uppercase()) && !totalKeyword.containsMatchIn(line.uppercase())
    }?.take(80)
}

/**
 * Turns the model's answer about the lines of a ticket, one per text line as
 * `name|quantity|amount|category`, into items, by the reading rules of docs/desglose.md. The app
 * does the sums and never invents a line to make them match.
 */
object ModelLinesParser {
    const val MAX_LINES = 40
    private const val MAX_ANSWER = 20_000

    private val bullet = Regex("""^\s*([-*•]|\d{1,3}[.)])\s+""")
    private val notLines = listOf("total", "subtotal", "iva", "base imponible", "efectivo", "tarjeta", "cambio")
    private val marks = Regex("""\p{Mn}+""")
    private val number = Regex("""[0-9.,]+""")
    private val quantityPattern = Regex("""\d{1,6}([.,]\d{1,3})?""")

    /**
     * [ticketText] is the text recognised in the photo: an amount that is not written there is left
     * at zero, to be checked. [truncated] when the model ran out of room: its last line is then
     * only half written.
     */
    fun parse(
        answer: String,
        currency: String,
        ticketText: String,
        truncated: Boolean = false,
        categories: CategorySet = CategorySet(),
        newId: () -> String,
    ): List<ReceiptItem> {
        var rows = answer.take(MAX_ANSWER).lines().filter { '|' in it }
        if (truncated || answer.length > MAX_ANSWER) rows = rows.dropLast(1)
        val written = amounts(ticketText, currency)
        return rows.take(MAX_LINES).mapNotNull { line(it, currency, written, categories, newId) }
    }

    /** Every number of the text that can be read as an amount of the currency. */
    fun amounts(text: String, currency: String): Set<Long> =
        number.findAll(text).mapNotNullTo(mutableSetOf()) { Money.parse(it.value.trim('.', ','), currency) }

    private fun line(
        row: String,
        currency: String,
        written: Set<Long>,
        categories: CategorySet,
        newId: () -> String,
    ): ReceiptItem? {
        val fields = row.replace(bullet, "").trim().removePrefix("|").removeSuffix("|")
            .split('|').map { it.trim().trim('*', '`').trim() }
        if (fields.size !in 2..4) return null
        val name = fields[0].take(80).trim()
        // "name" is the header of a table, and a row of dashes is its rule.
        if (name.none { it.isLetterOrDigit() } || name.equals("name", ignoreCase = true)) return null
        val folded = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD)
            .replace(marks, "").lowercase()
            // "TOTAL:" and "*Total*" say the same as "total".
            .trim { !it.isLetterOrDigit() }
        if (notLines.any { folded == it || folded.startsWith("$it ") }) return null
        val last = fields.last()
        val category = categories.named(last)
        // A new name is only one when it is said to be: anything else could be a misread.
        val suggested = last.takeIf { it.startsWith(NEW_PREFIX, ignoreCase = true) }
            ?.let { Category.clean(it.drop(NEW_PREFIX.length)) }
        val hasCategory = fields.size == 4 ||
            (fields.size == 3 && (category != null || suggested != null || last.equals("null", ignoreCase = true)))
        val amountIndex = if (hasCategory) fields.size - 2 else fields.size - 1
        val quantity = fields.getOrNull(amountIndex - 1)?.takeIf { amountIndex > 1 }
            ?.removeSuffix("x")?.trim()?.takeIf(quantityPattern::matches)?.replace(',', '.')?.take(12)
        return ReceiptItem(
            id = newId(),
            name = name,
            quantity = quantity,
            amountMinor = amount(fields[amountIndex], currency, written),
            category = category.takeIf { hasCategory },
            suggestedCategory = suggested.takeIf { hasCategory },
        )
    }

    /** Zero when it cannot be understood or is not printed on the ticket. */
    private fun amount(text: String, currency: String, written: Set<Long>): Long {
        val bare = text.replace(currency, "", ignoreCase = true).filterNot { it in "€$£¥ \u00a0+" }
        val value = Money.parse(bare.trim('-'), currency)?.takeIf { it in written } ?: return 0
        return if (bare.startsWith('-') || bare.endsWith('-')) -value else value
    }
}
