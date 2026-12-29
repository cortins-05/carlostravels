package com.cortins.carlostravels.domain

import kotlinx.serialization.json.JsonObject

/** Materialised state of one entity: the result of its newest event. */
data class EntityState(
    val entity: String,
    val entityId: String,
    val tripId: String,
    val hlc: String,
    val deleted: Boolean,
    val data: JsonObject,
)

/**
 * Last writer wins, per whole entity. Applying events is idempotent and the result does not
 * depend on the order in which they arrive.
 */
object Merge {
    /** Returns the new state, or null when the event does not change anything. */
    fun apply(current: EntityState?, event: Event): EntityState? {
        if (event.op != Op.PUT && event.op != Op.DELETE) return null
        if (!Hlc.isValid(event.hlc)) return null
        // A stored stamp that is not valid never wins over a valid one.
        if (current != null && event.hlc <= current.hlc && Hlc.isValid(current.hlc)) return null
        return EntityState(
            entity = event.entity,
            entityId = event.entityId,
            tripId = event.tripId,
            hlc = event.hlc,
            deleted = event.op == Op.DELETE,
            data = event.data,
        )
    }

    fun applyAll(
        initial: Map<Pair<String, String>, EntityState>,
        events: Iterable<Event>,
    ): Map<Pair<String, String>, EntityState> {
        val result = initial.toMutableMap()
        for (event in events) {
            // The six categories of always have the same id in every trip.
            val id = if (event.entity == EntityType.CATEGORY) "${event.tripId}/${event.entityId}" else event.entityId
            val key = event.entity to id
            apply(result[key], event)?.let { result[key] = it }
        }
        return result
    }
}
