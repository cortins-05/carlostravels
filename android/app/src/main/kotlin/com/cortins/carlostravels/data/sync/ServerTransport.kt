package com.cortins.carlostravels.data.sync

import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

@Serializable
private data class Trips(val trips: List<String>)

@Serializable
private data class StoredBatch(
    val tripId: String,
    val deviceId: String,
    val seq: Long,
    val content: String = "",
    val sha256: String = "",
)

@Serializable
private data class Batches(val batches: List<StoredBatch>)

@Serializable
private data class Changes(val batches: List<StoredBatch>, val cursor: String, val more: Boolean)

@Serializable
private data class Upload(
    val uploadId: String = "",
    val offset: Long,
    val size: Long,
    val complete: Boolean,
)

/**
 * The mailbox on the family's own server. [mayContinueOriginal] is asked before each piece of
 * an original, so that leaving wifi pauses it where it is.
 */
class ServerTransport(
    private val api: ServerApi,
    private val mayContinueOriginal: () -> Boolean = { true },
    private val chunkBytes: Long = CHUNK,
) : SyncTransport {
    private var cached: ServerInfo? = null

    private suspend fun info() = cached ?: api.info().also { cached = it }

    override suspend fun maxBatchBytes() = info().maxBatchBytes

    override suspend fun history(known: String?): String = api.family().historyId

    override suspend fun space(): Space = api.family().let { Space(it.usedBytes, it.quotaBytes) }

    override suspend fun pull(cursor: String): Pull {
        val request = api.request("v1", "changes", query = mapOf("after" to cursor, "limit" to "200"))
        val page = api.exchange(request) { with(api) { it.parse(Changes.serializer()) } }
        return Pull(
            page.batches.map {
                // Damaged on the way: better to ask again than to skip it for ever.
                if (it.sha256.isNotEmpty() && it.sha256 != sha256(it.content.toByteArray())) {
                    throw SyncException(Problem.CORRUPT)
                }
                BatchRef(it.tripId, it.deviceId, it.seq) to it.content
            },
            page.cursor,
            // A server that says "more" without moving would be asked for ever.
            page.more && page.cursor != cursor,
        )
    }

    override suspend fun trips(): List<String> =
        api.exchange(api.request("v1", "trips")) { with(api) { it.parse(Trips.serializer()).trips } }

    override suspend fun batches(tripId: String): List<BatchRef> =
        api.exchange(api.request("v1", "trips", tripId, "batches")) { response ->
            with(api) { response.parse(Batches.serializer()) }.batches.map { BatchRef(it.tripId, it.deviceId, it.seq) }
        }

    private fun batch(ref: BatchRef) =
        api.request("v1", "trips", ref.tripId, "batches", ref.deviceId, ref.seq.toString())

    override suspend fun readBatch(ref: BatchRef): String = api.exchange(batch(ref)) { response ->
        if (response.code != 200) with(api) { response.fail() }
        response.body.string()
    }

    override suspend fun writeBatch(ref: BatchRef, content: String) {
        api.exchange(batch(ref).put(content.toByteArray().toRequestBody(jsonType))) { response ->
            with(api) {
                // 201 stored, 200 it was already there. Anything else is not a confirmation.
                if (response.code != 200 && response.code != 201) response.fail()
                if (response.errorBody()?.containsKey("created") != true) {
                    throw SyncException(Problem.NOT_OUR_SERVER)
                }
            }
        }
    }

    private fun media(tripId: String, mediaId: String) = api.request("v1", "trips", tripId, "media", mediaId)

    private fun original(tripId: String, mediaId: String, ext: String) =
        api.request("v1", "trips", tripId, "originals", mediaId, ext)

    /** 404 only means that it is not there yet. */
    private fun Response.absent(): Boolean = with(api) {
        code == 404 && (request.method == "HEAD" || errorBody()?.containsKey("error") == true)
    }

    private fun Response.stored(): Boolean {
        if (absent()) return false
        if (code != 200) with(api) { fail() }
        if (header(DIGEST) == null) throw SyncException(Problem.NOT_OUR_SERVER)
        return true
    }

    override suspend fun hasMedia(tripId: String, mediaId: String) =
        api.exchange(media(tripId, mediaId).head()) { it.stored() }

    override suspend fun hasOriginal(tripId: String, mediaId: String, ext: String) =
        api.exchange(original(tripId, mediaId, ext).head()) { it.stored() }

    override suspend fun readMedia(tripId: String, mediaId: String, target: File) =
        download(media(tripId, mediaId), target)

    override suspend fun readOriginal(tripId: String, mediaId: String, ext: String, target: File) =
        download(original(tripId, mediaId, ext), target)

    private suspend fun download(request: okhttp3.Request.Builder, target: File): Boolean =
        api.exchange(request) { response ->
            if (!response.stored()) return@exchange false
            if (response.saveTo(target, "SHA-256") != response.header(DIGEST)) throw SyncException(Problem.CORRUPT)
            true
        }

    override suspend fun writeMedia(tripId: String, mediaId: String, source: File) {
        try {
            upload(tripId, "media", mediaId, "jpg", source) { true }
        } catch (e: SyncException) {
            // Another copy of this picture is already there.
            if (e.problem != Problem.CONFLICT) throw e
        }
    }

    override suspend fun writeOriginal(tripId: String, mediaId: String, ext: String, source: File) =
        upload(tripId, "originals", mediaId, ext, source, mayContinueOriginal)

    /**
     * Sends a file in pieces and returns only once the server says it has all of it with the
     * right digest. Starting again continues where the server got to.
     */
    private suspend fun upload(
        tripId: String,
        kind: String,
        mediaId: String,
        ext: String,
        source: File,
        mayContinue: () -> Boolean,
    ) {
        val size = source.length()
        val declaration = buildJsonObject {
            put("tripId", tripId)
            put("kind", kind)
            put("mediaId", mediaId)
            put("ext", ext)
            put("size", size)
            put("sha256", source.digest("SHA-256"))
        }
        val piece = minOf(chunkBytes, info().maxChunkBytes)
        var failures = 0
        var corrupt = 0
        while (true) {
            if (!mayContinue()) throw SyncException(Problem.WAITING_WIFI)
            var state = api.exchange(api.request("v1", "uploads").post(with(api) { declaration.body() })) {
                with(api) { it.parse(Upload.serializer()) }
            }
            while (!state.complete) {
                if (!mayContinue()) throw SyncException(Problem.WAITING_WIFI)
                val offset = state.offset.coerceIn(0, size)
                currentCoroutineContext()[SentBytes]?.at?.invoke(offset)
                val length = minOf(piece, size - offset)
                val request = api.request("v1", "uploads", state.uploadId)
                    .header("Upload-Offset", offset.toString())
                    .patch(SliceBody(source, offset, length))
                val next = api.exchange(request) { response ->
                    with(api) {
                        val error = response.errorBody()
                        val reason = error?.get("error")?.toString()?.trim('"')
                        when {
                            response.code == 409 && reason == "wrong_offset" ->
                                state.copy(offset = error.long("offset") ?: 0)
                            // Gone, busy or damaged on the way: declare the file again.
                            response.code == 404 && error != null -> null
                            response.code == 409 && reason == "upload_busy" -> null
                            response.code == 422 -> {
                                corrupt++
                                null
                            }
                            else -> response.parse(Upload.serializer())
                        }
                    }
                }
                // Every answer must move forward; otherwise give up and let the next run resume.
                if (next == null || (!next.complete && next.offset <= offset)) failures++
                if (failures > MAX_FAILURES) throw SyncException(Problem.SERVER_ERROR)
                if (corrupt > 1) throw SyncException(Problem.CORRUPT)
                if (next == null) {
                    delay(RETRY_MILLIS)
                    break
                }
                state = next
            }
            if (state.complete) return
        }
    }

    private companion object {
        const val DIGEST = "X-Content-SHA256"
        const val CHUNK = 8L * 1024 * 1024
        const val MAX_FAILURES = 5
        const val RETRY_MILLIS = 1000L
    }
}
