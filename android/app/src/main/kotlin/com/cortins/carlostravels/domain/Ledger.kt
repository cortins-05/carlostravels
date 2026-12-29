package com.cortins.carlostravels.domain

data class Transfer(val fromId: String, val toId: String, val amountMinor: Long)

data class Totals(
    val totalMinor: Long,
    val paidByMember: Map<String, Long>,
    val balances: Map<String, Long>,
    val transfers: List<Transfer>,
    /** Amount per person when every expense is shared by the whole group, otherwise null. */
    val perPersonMinor: Long?,
    /** What falls to each person, which is not what they paid. */
    val consumedByMember: Map<String, Long>,
    /** Adds up to [totalMinor]; keys are ids of active categories. */
    val byCategory: Map<String, Long>,
)

object Ledger {
    /** Equal parts; leftover units go one by one to participants sorted by id. */
    fun split(totalMinor: Long, participantIds: Collection<String>): Map<String, Long> {
        val ids = participantIds.distinct().sorted()
        if (ids.isEmpty()) return emptyMap()
        val share = totalMinor / ids.size
        val remainder = totalMinor % ids.size
        val step = if (remainder < 0) -1L else 1L
        val extra = kotlin.math.abs(remainder)
        return ids.withIndex().associate { (index, id) -> id to share + if (index < extra) step else 0L }
    }

    /** What each participant consumed of [total], the expense's amount in any currency. */
    fun shares(expense: Expense, total: Long): Map<String, Long> =
        if (Breakdown.applies(expense)) Breakdown.shares(expense, total) else split(total, expense.participantIds)

    /** Positive means the group owes this member; the balances always add up to zero. */
    fun balances(expenses: List<Expense>, baseCurrency: String): Map<String, Long> {
        val result = mutableMapOf<String, Long>()
        for (expense in expenses) {
            if (expense.participantIds.isEmpty()) continue
            val total = baseAmount(expense, baseCurrency) ?: continue
            result.merge(expense.payerId, total, Long::plus)
            for ((id, share) in shares(expense, total)) result.merge(id, -share, Long::plus)
        }
        return result
    }

    /** The largest debtor pays the largest creditor, repeatedly; ties are broken by id. */
    fun settle(balances: Map<String, Long>): List<Transfer> {
        val open = balances.filterValues { it != 0L }.toMutableMap()
        val transfers = mutableListOf<Transfer>()
        val order = compareBy<Map.Entry<String, Long>> { -kotlin.math.abs(it.value) }.thenBy { it.key }
        while (true) {
            val debtor = open.entries.filter { it.value < 0 }.minWithOrNull(order) ?: break
            val creditor = open.entries.filter { it.value > 0 }.minWithOrNull(order) ?: break
            val amount = minOf(-debtor.value, creditor.value)
            val from = debtor.key
            val to = creditor.key
            transfers += Transfer(from, to, amount)
            open[from] = open.getValue(from) + amount
            open[to] = open.getValue(to) - amount
            open.values.removeAll { it == 0L }
        }
        return transfers
    }

    /** The amount in the trip's currency, or null when the stored rate is unusable. */
    fun baseAmount(expense: Expense, baseCurrency: String): Long? =
        Money.toBaseOrNull(expense.amountMinor, expense.currency, expense.rateToBase, baseCurrency)

    fun totals(
        expenses: List<Expense>,
        baseCurrency: String,
        memberIds: List<String>,
        categorySet: CategorySet = CategorySet(),
    ): Totals {
        val amounts = expenses.filter { it.participantIds.isNotEmpty() }
            .mapNotNull { expense -> baseAmount(expense, baseCurrency)?.let { expense to it } }
        val counted = amounts.map { it.first }
        val total = amounts.sumOf { it.second }
        val paid = amounts.groupBy { it.first.payerId }
            .mapValues { (_, list) -> list.sumOf { it.second } }
        val balances = balances(counted, baseCurrency)
        val everyone = memberIds.toSet()
        val shared = everyone.isNotEmpty() &&
            counted.all { it.participantIds.toSet() == everyone && !Breakdown.restricts(it) }
        val consumed = mutableMapOf<String, Long>()
        val categories = mutableMapOf<String, Long>()
        for ((expense, amount) in amounts) {
            for ((id, share) in shares(expense, amount)) consumed.merge(id, share, Long::plus)
            for ((category, part) in Breakdown.categories(expense, amount, categorySet)) categories.merge(category, part, Long::plus)
        }
        return Totals(
            totalMinor = total,
            paidByMember = paid,
            balances = balances,
            transfers = settle(balances),
            perPersonMinor = if (shared && counted.isNotEmpty()) total / everyone.size else null,
            consumedByMember = consumed,
            byCategory = categories,
        )
    }
}
