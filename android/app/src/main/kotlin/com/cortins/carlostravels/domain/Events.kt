package com.cortins.carlostravels.domain

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object Op {
    const val PUT = "put"
    const val DELETE = "delete"
}

@Serializable
data class Event(
    val id: String,
    val entity: String,
    val entityId: String,
    val tripId: String,
    val op: String,
    val hlc: String,
    val data: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class Batch(val v: Int, val deviceId: String, val seq: Long, val events: List<Event>)

sealed interface BatchDecodeResult {
    data class Ok(val batch: Batch) : BatchDecodeResult

    /** Written by a newer app: neither applied nor discarded. */
    data class NeedsUpdate(val version: Int) : BatchDecodeResult

    data object Invalid : BatchDecodeResult
}

object EventCodec {
    const val VERSION = 1

    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    fun encodeBatch(batch: Batch): String = json.encodeToString(Batch.serializer(), batch)

    fun decodeBatch(text: String): BatchDecodeResult = try {
        val root = json.parseToJsonElement(text).jsonObject
        val version = root["v"]?.jsonPrimitive?.intOrNull
        when {
            version == null -> BatchDecodeResult.Invalid
            version != VERSION -> BatchDecodeResult.NeedsUpdate(version)
            else -> BatchDecodeResult.Ok(json.decodeFromJsonElement<Batch>(root))
        }
    } catch (_: IllegalArgumentException) {
        // SerializationException is an IllegalArgumentException too.
        BatchDecodeResult.Invalid
    }

    inline fun <reified T> encodeData(value: T): JsonObject =
        json.encodeToJsonElement(value).jsonObject

    fun <T> decodeData(serializer: KSerializer<T>, data: JsonObject): T? = try {
        json.decodeFromJsonElement(serializer, data)
    } catch (_: IllegalArgumentException) {
        null
    }
}
