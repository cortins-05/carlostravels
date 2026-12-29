package com.cortins.carlostravels.data

import androidx.room.withTransaction
import com.cortins.carlostravels.data.db.AppDatabase
import com.cortins.carlostravels.data.db.EntityRow
import com.cortins.carlostravels.data.db.EventRow
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.EntityState
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Event
import com.cortins.carlostravels.domain.EventCodec
import com.cortins.carlostravels.domain.Hlc
import com.cortins.carlostravels.domain.HlcClock
import com.cortins.carlostravels.domain.Merge
import com.cortins.carlostravels.domain.Op
import com.cortins.carlostravels.domain.Record
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.domain.TripState
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.serializer

fun newId(): String = UUID.randomUUID().toString()

/** A change to be turned into an event. */
data class Change(val entity: String, val entityId: String, val tripId: String, val data: JsonObject?) {
    companion object {
        inline fun <reified T> put(entity: String, tripId: String, id: String, value: T) =
            Change(entity, id, tripId, EventCodec.encodeData(value))

        fun delete(entity: String, tripId: String, id: String) = Change(entity, id, tripId, null)
    }
}

private const val PAGE = 500

/**
 * How an entity is stored. A category is its trip and its id, because the six of always have the
 * same id in every trip; events keep the plain id.
 */
private fun rowId(entity: String, tripId: String, id: String) =
    if (entity == EntityType.CATEGORY) "$tripId/$id" else id

/** The shape of every identifier this app creates. */
private val identifier = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

class TripRepository(
    private val db: AppDatabase,
    val deviceId: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.dao()
    private val clock = HlcClock(deviceId, now)
    private var clockLoaded = false

    /** Writes every change as an event and applies it, all in one transaction. */
    suspend fun write(vararg changes: Change) = write(changes.toList())

    suspend fun write(changes: List<Change>) {
        db.withTransaction {
            if (!clockLoaded) {
                dao.maxHlc()?.let(clock::observe)
                clockLoaded = true
            }
            for (change in changes) {
                val event = Event(
                    id = newId(),
                    entity = change.entity,
                    entityId = change.entityId,
                    tripId = change.tripId,
                    op = if (change.data == null) Op.DELETE else Op.PUT,
                    hlc = clock.tick(),
                    data = change.data ?: JsonObject(emptyMap()),
                )
                store(event, outbox = true)
            }
        }
    }

    suspend inline fun <reified T> put(entity: String, tripId: String, id: String, value: T) =
        write(Change.put(entity, tripId, id, value))

    suspend fun delete(entity: String, tripId: String, id: String) =
        write(Change.delete(entity, tripId, id))

    /**
     * Applies events written by other devices. Repeated or old events change nothing, and events
     * with a malformed stamp are ignored. Returns how many were left for later because their stamp
     * is too far ahead of this phone's clock: the caller must offer them again.
     *
     * An event about something held by a trip that [mayTouch] refuses is ignored, whatever trip
     * it claims to be of.
     */
    suspend fun applyRemote(events: List<Event>, mayTouch: (tripId: String) -> Boolean = { true }): Int {
        var deferred = 0
        db.withTransaction {
            for (event in events) {
                if (!Hlc.isValid(event.hlc)) continue
                if (Hlc.isTooFarAhead(event.hlc, now())) {
                    deferred++
                    continue
                }
                clock.observe(event.hlc)
                val held = dao.entity(event.entity, rowId(event.entity, event.tripId, event.entityId))?.tripId
                if (held != null && held != event.tripId && !mayTouch(held)) continue
                store(event, outbox = false)
            }
        }
        return deferred
    }

    private suspend fun store(event: Event, outbox: Boolean) {
        val key = rowId(event.entity, event.tripId, event.entityId)
        val inserted = dao.insertEvent(
            EventRow(
                event.id, event.entity, event.entityId, event.tripId, event.op, event.hlc,
                event.data.toString(), outbox,
            ),
        )
        if (inserted == -1L) return
        val current = dao.entity(event.entity, key)?.let {
            EntityState(it.entity, it.entityId, it.tripId, it.hlc, it.deleted, parse(it.data))
        }
        Merge.apply(current, event)?.let {
            dao.upsertEntity(
                EntityRow(it.entity, key, it.tripId, it.hlc, it.deleted, it.data.toString()),
            )
        }
    }

    suspend fun outbox(): List<Event> = dao.outbox().map {
        Event(it.id, it.entity, it.entityId, it.tripId, it.op, it.hlc, parse(it.data))
    }

    suspend fun markSent(ids: List<String>) {
        ids.chunked(500).forEach { dao.markSent(it) }
    }

    /** Queues everything known of these trips, other people's changes included, to be uploaded again. */
    suspend fun requeue(tripIds: Collection<String>) {
        tripIds.chunked(500).forEach { dao.requeue(it) }
    }

    /** Every trip the log speaks of, deleted ones included. */
    suspend fun knownTripIds(): List<String> = dao.tripIds()

    suspend fun knows(tripId: String): Boolean = dao.eventsOfTrip(tripId) > 0

    /** Takes these trips off this phone, as if they had never arrived. */
    suspend fun erase(tripIds: Collection<String>) = db.withTransaction {
        tripIds.chunked(500).forEach {
            dao.eraseEvents(it)
            dao.eraseEntities(it)
        }
    }

    suspend fun eraseMeta(prefix: String) = dao.eraseMeta(prefix)

    /**
     * Every identifier that appears anywhere in the log: what a photo was, is or pointed to before
     * it was changed or deleted. Null when the log is empty, which says nothing about the files.
     */
    suspend fun mentionedIds(): Set<String>? {
        val ids = HashSet<String>()
        var events = 0
        // One view of the log from start to end.
        db.withTransaction {
            while (true) {
                val page = dao.eventData(PAGE, events)
                for (data in page) identifier.findAll(data).forEach { ids += it.value.lowercase() }
                events += page.size
                if (page.size < PAGE) break
            }
        }
        return ids.takeIf { events > 0 }
    }

    suspend fun meta(key: String): String? = dao.meta(key)

    suspend fun setMeta(key: String, value: String) =
        dao.setMeta(com.cortins.carlostravels.data.db.MetaRow(key, value))

    /** Emits after every write. */
    fun changes(): Flow<Int> = dao.changes()

    fun trips(): Flow<List<Record<Trip>>> = dao.observeByType(EntityType.TRIP).map { rows ->
        rows.records(serializer<Trip>()).sortedByDescending { it.value.startDate }
    }

    suspend fun tripList(): List<Record<Trip>> = dao.byType(EntityType.TRIP).records(serializer<Trip>())

    /** Null when the trip does not exist or was deleted. */
    fun tripState(tripId: String, myMemberId: (List<Pair<String, String>>) -> String): Flow<TripState?> =
        dao.observeTrip(tripId).map { toState(it, myMemberId) }

    suspend fun tripStateNow(tripId: String): TripState? = toState(dao.tripRows(tripId)) { "" }

    private fun toState(rows: List<EntityRow>, myMemberId: (List<Pair<String, String>>) -> String): TripState? {
        val byType = rows.groupBy { it.entity }
        fun <T> of(type: String, serializer: KSerializer<T>) = byType[type].orEmpty().records(serializer)
        val trip = of(EntityType.TRIP, serializer<Trip>()).firstOrNull() ?: return null
        val members = of(EntityType.MEMBER, serializer<com.cortins.carlostravels.domain.Member>())
            .sortedBy { it.hlc }
        return TripState(
            trip = trip,
            members = members,
            photos = of(EntityType.PHOTO, serializer<com.cortins.carlostravels.domain.Photo>())
                .sortedBy { it.value.takenAt },
            notes = of(EntityType.NOTE, serializer<com.cortins.carlostravels.domain.Note>())
                .sortedBy { it.value.createdAt },
            places = of(EntityType.PLACE, serializer<com.cortins.carlostravels.domain.Place>())
                .sortedBy { it.value.visitedAt },
            expenses = of(EntityType.EXPENSE, serializer<com.cortins.carlostravels.domain.Expense>())
                .sortedWith(compareBy({ it.value.day }, { it.hlc })),
            receipts = of(EntityType.RECEIPT, serializer<com.cortins.carlostravels.domain.Receipt>()),
            readings = of(EntityType.RECEIPT_READING, serializer<com.cortins.carlostravels.domain.ReceiptReading>()),
            myMemberId = myMemberId(members.map { it.id to it.value.name }),
            storedCategories = byType[EntityType.CATEGORY].orEmpty().mapNotNull { row ->
                val id = row.entityId.removePrefix("${row.tripId}/")
                Category.decode(parse(row.data))?.let { Record(id, row.tripId, it, row.hlc) }
            },
        )
    }

    private fun <T> List<EntityRow>.records(serializer: KSerializer<T>): List<Record<T>> = mapNotNull { row ->
        EventCodec.decodeData(serializer, parse(row.data))?.let { Record(row.entityId, row.tripId, it, row.hlc) }
    }

    private fun parse(data: String): JsonObject =
        EventCodec.json.decodeFromString(JsonObject.serializer(), data)
}
