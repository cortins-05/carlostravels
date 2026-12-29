package com.cortins.carlostravels.domain

import java.math.BigInteger
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One line of a ticket. */
@Serializable
data class ReceiptItem(
    val id: String,
    val name: String,
    val quantity: String? = null,
    /** Minor units of the expense's currency; negative for a discount. */
    val amountMinor: Long,
    val category: String? = null,
    /** Who had it, among the expense's participants; null means all of them. */
    val participantIds: List<String>? = null,
    /** Only in a reading: a name proposed for a new category. */
    val suggestedCategory: String? = null,
)

/** The limits and the sums of docs/desglose.md, fixed by docs/vectores/desglose.json. */
object Breakdown {
    const val MAX_ITEMS = 200
    const val MAX_AMOUNT = 1_000_000_000_000_000L

    /**
     * The lines in [element], or an empty list: one line that is not right discards them all, and
     * the expense is still read with its total.
     */
    fun decode(element: JsonElement): List<ReceiptItem> {
        val array = element as? JsonArray ?: return emptyList()
        if (array.size > MAX_ITEMS) return emptyList()
        return array.map { item(it) ?: return emptyList() }
    }

    private fun item(element: JsonElement): ReceiptItem? {
        val line = element as? JsonObject ?: return null
        fun present(key: String) = line[key]?.takeIf { it != JsonNull }
        fun string(value: JsonElement?) = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
        val id = string(present("id")) ?: return null
        val name = string(present("name")) ?: return null
        val amount = (present("amountMinor") as? JsonPrimitive)?.takeUnless { it.isString }
            ?.content?.toLongOrNull()?.takeIf { it in -MAX_AMOUNT..MAX_AMOUNT } ?: return null
        val quantity = present("quantity")?.let { string(it) ?: return null }
        val category = present("category")?.let { string(it) ?: return null }
        val participants = present("participantIds")?.let { value ->
            (value as? JsonArray ?: return null).map { string(it) ?: return null }
        }
        // Anything else than text is ignored, without discarding the line.
        return ReceiptItem(id, name, quantity, amount, category, participants, string(present("suggestedCategory")))
    }

    private fun hasLines(expense: Expense): Boolean {
        val items = expense.items
        return !items.isNullOrEmpty() && items.size <= MAX_ITEMS && expense.amountMinor in -MAX_AMOUNT..MAX_AMOUNT
    }

    /** Whether the lines take part in the accounts. */
    fun applies(expense: Expense): Boolean = hasLines(expense) && expense.participantIds.isNotEmpty()

    /** Who shares [item]: its own people that are in the expense, or else everyone in it. */
    fun participants(item: ReceiptItem, expense: Expense): Set<String> {
        val all = expense.participantIds.toSet()
        return item.participantIds.orEmpty().filterTo(mutableSetOf()) { it in all }.ifEmpty { all }
    }

    /** True when some line leaves somebody of the expense out. */
    fun restricts(expense: Expense): Boolean = applies(expense) &&
        expense.items.orEmpty().any { participants(it, expense).size != expense.participantIds.toSet().size }

    /** The total minus the lines, "Sin desglosar"; null without a breakdown. */
    fun unitemized(expense: Expense): Long? =
        if (hasLines(expense)) expense.amountMinor - expense.items.orEmpty().sumOf { it.amountMinor } else null

    /**
     * What each person weighs, in the expense's currency, without rounding anything: every weight
     * is a numerator over one common denominator, and they add up to the amount times it.
     */
    private fun weights(expense: Expense): Map<String, BigInteger> {
        val items = expense.items.orEmpty()
        val everyone = expense.participantIds.distinct()
        val shared = items.map { participants(it, expense) }
        // The least common multiple of the number of people of each line.
        val common = shared.map { BigInteger.valueOf(it.size.toLong()) }.distinct()
            .fold(BigInteger.ONE) { all, count -> all / all.gcd(count) * count }
        val subtotals = everyone.associateWithTo(mutableMapOf()) { BigInteger.ZERO }
        items.zip(shared).forEach { (item, people) ->
            val part = BigInteger.valueOf(item.amountMinor) * (common / BigInteger.valueOf(people.size.toLong()))
            for (id in people) subtotals[id] = subtotals.getValue(id) + part
        }
        val difference = BigInteger.valueOf(expense.amountMinor) * common - subtotals.values.sumExactly()
        val positive = subtotals.values.filter { it.signum() > 0 }.sumExactly()
        return if (positive.signum() == 0) {
            // Nobody has a positive subtotal: the difference goes in equal parts.
            val count = BigInteger.valueOf(everyone.size.toLong())
            subtotals.mapValues { it.value * count + difference }
        } else {
            subtotals.mapValues { it.value * if (it.value.signum() > 0) positive + difference else positive }
        }
    }

    private fun Collection<BigInteger>.sumExactly() = fold(BigInteger.ZERO, BigInteger::add)

    /**
     * [total], the expense's amount converted or not, split by what each person weighs. In equal
     * parts, as without lines, when some part would be beyond what an amount may be.
     */
    fun shares(expense: Expense, total: Long): Map<String, Long> =
        apportion(total, weights(expense)) ?: Ledger.split(total, expense.participantIds)

    /** [total] split by category; lines without one, and the difference, go to the expense's. */
    fun categories(expense: Expense, total: Long, set: CategorySet = CategorySet()): Map<String, Long> {
        // Resolved before adding up and rounding.
        val own = set.resolve(expense.category)
        if (!applies(expense)) return mapOf(own to total)
        val weights = mutableMapOf<String, Long>()
        for (item in expense.items.orEmpty()) {
            weights.merge(item.category?.let(set::resolve) ?: own, item.amountMinor, Long::plus)
        }
        weights.merge(own, unitemized(expense) ?: 0L, Long::plus)
        return apportion(total, weights.mapValues { BigInteger.valueOf(it.value) }) ?: mapOf(own to total)
    }

    /**
     * Largest remainder: floor(total × weight / sum of weights) each, and the units left over one
     * by one to the largest remainders, ties by key. All zero when the weights add up to zero.
     * Null when a part is beyond what an amount may be.
     */
    fun apportion(total: Long, weights: Map<String, BigInteger>): Map<String, Long>? {
        var sum = weights.values.sumExactly()
        if (sum.signum() == 0) return weights.mapValues { 0L }
        val flipped = sum.signum() < 0
        sum = sum.abs()
        val limit = BigInteger.valueOf(MAX_AMOUNT)
        val shares = mutableMapOf<String, Long>()
        val remainders = mutableMapOf<String, BigInteger>()
        var left = BigInteger.valueOf(total)
        for ((key, weight) in weights) {
            val product = BigInteger.valueOf(total) * (if (flipped) weight.negate() else weight)
            var (quotient, remainder) = product.divideAndRemainder(sum)
            // Towards minus infinity, not towards zero.
            if (remainder.signum() < 0) {
                quotient -= BigInteger.ONE
                remainder += sum
            }
            if (quotient.abs() > limit) return null
            shares[key] = quotient.toLong()
            remainders[key] = remainder
            left -= quotient
        }
        // The remainders add up to what is left times the sum: fewer units than there are keys.
        weights.keys.sortedWith(compareByDescending<String> { remainders.getValue(it) }.thenBy { it })
            .take(left.toInt())
            .forEach { shares[it] = shares.getValue(it) + 1 }
        return if (shares.values.all { it in -MAX_AMOUNT..MAX_AMOUNT }) shares else null
    }
}

/** Lines as stored in an expense: all of them or none. */
object ExpenseItemsSerializer : KSerializer<List<ReceiptItem>> {
    private val list = ListSerializer(ReceiptItem.serializer())
    override val descriptor: SerialDescriptor = list.descriptor

    // A proposal of the reading is not part of the expense.
    override fun serialize(encoder: Encoder, value: List<ReceiptItem>) =
        list.serialize(encoder, value.map { it.copy(suggestedCategory = null) })

    override fun deserialize(decoder: Decoder): List<ReceiptItem> =
        Breakdown.decode((decoder as JsonDecoder).decodeJsonElement()).map { it.copy(suggestedCategory = null) }
}

/** A reading says what is on the ticket, not who had it. */
object ReadingItemsSerializer : KSerializer<List<ReceiptItem>> {
    private val list = ListSerializer(ReceiptItem.serializer())
    override val descriptor: SerialDescriptor = list.descriptor

    override fun serialize(encoder: Encoder, value: List<ReceiptItem>) = list.serialize(encoder, value)

    override fun deserialize(decoder: Decoder): List<ReceiptItem> =
        Breakdown.decode((decoder as JsonDecoder).decodeJsonElement()).map { it.copy(participantIds = null) }
}

/** Text, or nothing: an optional field of the wrong kind does not discard the rest. */
object LenientString : KSerializer<String?> {
    override val descriptor: SerialDescriptor = String.serializer().descriptor

    override fun serialize(encoder: Encoder, value: String?) = encoder.encodeString(value.orEmpty())

    override fun deserialize(decoder: Decoder): String? =
        ((decoder as JsonDecoder).decodeJsonElement() as? JsonPrimitive)?.takeIf { it != JsonNull && it.isString }?.content
}
