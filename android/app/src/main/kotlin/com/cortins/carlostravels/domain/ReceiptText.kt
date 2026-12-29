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
) {
    /** A reading is only useful, and only marked ok, when it found the total. */
    val ok: Boolean get() = amountMinor != null
}

/** Turns the model's answer into a proposal, discarding anything that does not validate. */
object ModelAnswerParser {
    fun parse(answer: String, baseCurrency: String): ReceiptProposal? {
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
            category = text("category")?.lowercase()?.takeIf { it in Category.all },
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
