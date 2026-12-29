package com.cortins.carlostravels.domain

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
    /** The total stands next to a word that says it is the total. */
    val totalByWord: Boolean = false,
    /** Two readings disagree about the total: the person has to look. */
    val doubtfulTotal: Boolean = false,
) {
    /** A reading is only useful, and only marked ok, when it found the total. */
    val ok: Boolean get() = amountMinor != null
}

/** How a line of the model's answer says that no category fits. */
const val NEW_PREFIX = "new:"

/** The model is given names; the six are also understood by their ids. */
private fun CategorySet.named(answer: String): String? =
    answer.lowercase().takeIf { it in active } ?: match(answer)

/**
 * Turns the model's answer into a proposal, discarding anything that does not validate. An answer
 * with text around it, or cut short, keeps every field that is complete.
 */
object ModelAnswerParser {
    private val keys = listOf("merchant", "date", "total", "currency", "category", "suggestedCategory")

    fun parse(
        answer: String,
        baseCurrency: String,
        categories: CategorySet = CategorySet(),
        ticketText: String = "",
    ): ReceiptProposal? {
        val start = answer.indexOf('{')
        if (start < 0) return null
        val values = whole(answer.substring(start)) ?: recovered(answer.substring(start))
        if (values.isEmpty()) return null
        fun text(key: String): String? = values[key]?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

        val written = text("total")
        val currency = text("currency")?.let { TicketText.currencyCode(it, ticketText) }
            // "RMB 380.00" says it too.
            ?: written?.let { TicketText.currencies(it).singleOrNull() }
        val amount = written?.takeUnless { it.trimStart().startsWith("-") }
            ?.let { total -> TicketText.figures(total).singleOrNull()?.minor(currency ?: baseCurrency) }
            ?.takeIf { it > 0 }
        val date = text("date")?.let { TicketText.datesIn(it).distinct().singleOrNull() }
        return ReceiptProposal(
            merchant = text("merchant")?.take(80),
            date = date,
            amountMinor = amount,
            currency = currency,
            category = text("category")?.let(categories::named),
            suggestedCategory = text("suggestedCategory")?.let(Category::clean),
        )
    }

    private fun whole(json: String): Map<String, String?>? {
        val end = json.lastIndexOf('}')
        if (end < 0) return null
        val read = try {
            EventCodec.json.parseToJsonElement(json.substring(0, end + 1)).jsonObject
        } catch (_: IllegalArgumentException) {
            return null
        }
        return keys.associateWith { (read[it] as? JsonPrimitive)?.contentOrNull }
    }

    /** Field by field, only those that are closed: half a number is another number. */
    private fun recovered(json: String): Map<String, String?> = keys.mapNotNull { key ->
        val found = Regex("\"$key\"\\s*:\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|-?[0-9.]+(?=\\s*[,}\\n]))").find(json)
            ?: return@mapNotNull null
        val value = found.groupValues[1]
        val content = try {
            (EventCodec.json.parseToJsonElement(value) as? JsonPrimitive)?.contentOrNull
        } catch (_: IllegalArgumentException) {
            null
        }
        key to content
    }.toMap()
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

/**
 * What the model said, completed with what the rules find in the text of the ticket. When the
 * totals disagree, the one printed next to a total word wins and is marked for review. When the
 * currencies do, it is left to be chosen.
 */
fun completed(model: ReceiptProposal?, text: ReceiptProposal?, baseCurrency: String): ReceiptProposal? {
    if (model == null) return text
    if (text == null) return model
    val contradicted = model.currency != null && text.currency != null && model.currency != text.currency
    val currency = if (contradicted) null else model.currency ?: text.currency
    // Each amount was counted with the decimals of its own currency, or of the base one.
    fun amount(of: ReceiptProposal): Long? = of.amountMinor?.let {
        java.math.BigDecimal.valueOf(it, Money.decimals(of.currency ?: baseCurrency))
            .movePointRight(Money.decimals(currency ?: baseCurrency))
            .setScale(0, java.math.RoundingMode.HALF_UP).toLong()
    }
    val mine = amount(model)
    val printed = amount(text)
    val disagree = mine != null && printed != null && mine != printed && text.totalByWord
    return model.copy(
        merchant = model.merchant ?: text.merchant,
        date = model.date ?: text.date,
        amountMinor = if (disagree) printed else mine ?: printed,
        currency = currency,
        category = model.category ?: text.category.takeIf { model.suggestedCategory == null },
        totalByWord = text.totalByWord && (mine == null || disagree || mine == printed),
        doubtfulTotal = disagree || model.doubtfulTotal || (mine == null && text.doubtfulTotal),
    )
}
