package com.cortins.carlostravels.data.sync

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** What travels, in the words of the screen. */
enum class Load { CHANGES, PHOTOS, ORIGINALS }

/** One thing still to travel. [bytes] is zero when its size is not known, as with downloads. */
data class Item(val up: Boolean, val load: Load, val key: String, val bytes: Long = 0)

data class Amount(val done: Int = 0, val total: Int = 0, val doneBytes: Long = 0, val bytes: Long = 0) {
    val left: Int get() = total - done
    val leftBytes: Long get() = bytes - doneBytes

    operator fun plus(other: Amount) =
        Amount(done + other.done, total + other.total, doneBytes + other.doneBytes, bytes + other.bytes)
}

/** While [running] it describes this run; otherwise, what is left for the next one. */
data class SyncProgress(
    val running: Boolean = false,
    val up: Map<Load, Amount> = emptyMap(),
    val down: Map<Load, Amount> = emptyMap(),
    /** How full the bars are. They never go back during a run; null when there is nothing to measure. */
    val upFraction: Float? = null,
    val downFraction: Float? = null,
) {
    fun up(load: Load) = up[load] ?: Amount()

    fun down(load: Load) = down[load] ?: Amount()
}

/**
 * Counts a run. Things found while it goes are added to the totals, which never shrink, and news
 * are passed on at most every [INTERVAL] milliseconds, however many photos there are.
 */
class SyncTracker(
    private val publish: (SyncProgress) -> Unit = {},
    private val running: Boolean = true,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private class Entry(val item: Item) {
        var sent = 0L
        var done = false
    }

    private val entries = LinkedHashMap<String, Entry>()
    private var published = 0L
    private var upFraction: Float? = null
    private var downFraction: Float? = null

    init {
        publish(snapshot())
    }

    @Synchronized
    fun include(items: List<Item>) {
        var added = false
        for (item in items) {
            val id = id(item.up, item.load, item.key)
            if (id !in entries) {
                entries[id] = Entry(item)
                added = true
            }
        }
        if (added) emit(true)
    }

    /** The mailbox has confirmed this much of a file going up, counted from its start. */
    @Synchronized
    fun sent(load: Load, key: String, offset: Long) {
        val entry = entries[id(true, load, key)] ?: return
        val value = offset.coerceIn(0, entry.item.bytes)
        if (value <= entry.sent) return
        // Where a resumed file starts from is worth telling at once.
        val first = entry.sent == 0L
        entry.sent = value
        emit(first)
    }

    @Synchronized
    fun done(up: Boolean, load: Load, key: String) {
        val entry = entries[id(up, load, key)]?.takeIf { !it.done } ?: return
        entry.done = true
        entry.sent = entry.item.bytes
        emit(entries.values.all { it.done })
    }

    @Synchronized
    fun snapshot(): SyncProgress {
        fun amounts(up: Boolean) = entries.values.filter { it.item.up == up }.groupBy { it.item.load }
            .mapValues { (_, list) ->
                Amount(list.count { it.done }, list.size, list.sumOf { it.sent }, list.sumOf { it.item.bytes })
            }
        val up = amounts(true)
        val down = amounts(false)
        upFraction = fraction(up.values, upFraction)
        downFraction = fraction(down.values, downFraction)
        return SyncProgress(running, up, down, upFraction, downFraction)
    }

    /** By size when every size is known, by number otherwise. */
    private fun fraction(amounts: Collection<Amount>, before: Float?): Float? {
        val all = amounts.fold(Amount(), Amount::plus)
        if (all.total == 0) return before
        val bySize = all.bytes > 0 && entries.values.none { it.item.load != Load.CHANGES && it.item.up && it.item.bytes == 0L }
        val value = if (bySize && amounts.any { it.bytes > 0 }) {
            all.doneBytes.toFloat() / all.bytes
        } else {
            all.done.toFloat() / all.total
        }
        return maxOf(value, before ?: 0f)
    }

    private fun emit(force: Boolean) {
        val time = now()
        if (!force && time - published < INTERVAL) return
        published = time
        publish(snapshot())
    }

    private fun id(up: Boolean, load: Load, key: String) = "$up/$load/$key"

    companion object {
        const val INTERVAL = 250L

        /** What is waiting while nothing runs. */
        fun waiting(items: List<Item>): SyncProgress =
            SyncTracker(running = false).apply { include(items) }.snapshot().copy(upFraction = null, downFraction = null)
    }
}

/** Lets an upload say where the mailbox got to, without knowing who is listening. */
class SentBytes(val at: (Long) -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SentBytes>
}
