package com.cortins.carlostravels.data.sync

import com.cortins.carlostravels.domain.Family
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Where an unfinished resumable upload is remembered, so that a restart continues it. */
interface UploadSessions {
    suspend fun load(key: String): String?

    suspend fun save(key: String, value: String)
}

/**
 * The mailbox in the family's Google Drive, with the drive.file permission only. Files are found
 * by their appProperties, never by name or folder: Drive allows repeated names, and two phones
 * can create the same folder at once. Folders only keep the account tidy.
 *
 * One instance serves one synchronisation: the listing is read once.
 */
class DriveTransport(
    private val api: DriveApi,
    private val family: Family,
    private val sessions: UploadSessions,
    private val mayContinueOriginal: () -> Boolean = { true },
    private val chunkBytes: Int = CHUNK,
) : SyncTransport {
    private var cached: MutableList<DriveFile>? = null

    private suspend fun index(): MutableList<DriveFile> = cached ?: api.list(
        "trashed = false and ${has(APP, APP_VALUE)} and ${has(FAMILY, family.id)}",
    ).toMutableList().also { cached = it }

    /** The oldest of the files with these properties, so that every phone picks the same one. */
    private suspend fun find(vararg properties: Pair<String, String>): DriveFile? =
        index().filter { file -> properties.all { file.appProperties[it.first] == it.second } }
            .minWithOrNull(compareBy<DriveFile> { it.createdTime }.thenBy { it.id })

    override suspend fun space(): Space = Space(index().sumOf { it.size?.toLongOrNull() ?: 0 }, null)

    /** The root folder stands for what was uploaded: if a person deletes it, it all goes again. */
    override suspend fun history(known: String?): String {
        if (known != null && api.file(known)?.trashed == false) return known
        return folder("root", "CarlosTravels", null)
    }

    override suspend fun trips(): List<String> =
        index().filter { it.appProperties[KIND] == BATCH }.mapNotNull { it.appProperties[TRIP] }.distinct()

    override suspend fun batches(tripId: String): List<BatchRef> = index()
        .filter { it.appProperties[KIND] == BATCH && it.appProperties[TRIP] == tripId }
        .mapNotNull {
            val device = it.appProperties[DEVICE] ?: return@mapNotNull null
            val seq = it.appProperties[SEQ]?.toLongOrNull() ?: return@mapNotNull null
            BatchRef(tripId, device, seq)
        }
        .distinct()

    private suspend fun batch(ref: BatchRef) =
        find(KIND to BATCH, TRIP to ref.tripId, DEVICE to ref.deviceId, SEQ to ref.seq.toString())

    override suspend fun readBatch(ref: BatchRef): String {
        val file = batch(ref) ?: throw SyncException(Problem.SERVER_ERROR)
        return api.send(content(file), download = true) { response ->
            val bytes = response.body.bytes()
            if (file.md5Checksum != null && md5(bytes) != file.md5Checksum) throw SyncException(Problem.CORRUPT)
            bytes.decodeToString()
        }
    }

    override suspend fun writeBatch(ref: BatchRef, content: String) {
        val bytes = content.toByteArray()
        val digest = md5(bytes)
        val existing = batch(ref)
        if (existing != null) {
            // A retry of an upload whose answer was lost, or a number already used.
            if (existing.md5Checksum == digest) return
            throw SyncException(Problem.CONFLICT)
        }
        val parent = tripFolder(ref.tripId, "events")
        val metadata = metadata(
            ref.name, parent,
            KIND to BATCH, TRIP to ref.tripId, DEVICE to ref.deviceId, SEQ to ref.seq.toString(),
        )
        val body = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metadata.toRequestBody(jsonType))
            .addPart(bytes.toRequestBody(jsonType))
            .build()
        val url = api.url("upload/drive/v3/files", "uploadType" to "multipart", "fields" to DriveApi.FIELDS)
        val file = api.send(Request.Builder().url(url).post(body)) { with(api) { it.parse<DriveFile>() } }
        confirm(file, digest)
    }

    override suspend fun hasMedia(tripId: String, mediaId: String) =
        find(KIND to MEDIA, TRIP to tripId, MEDIA_ID to mediaId) != null

    override suspend fun hasOriginal(tripId: String, mediaId: String, ext: String) =
        find(KIND to ORIGINAL, TRIP to tripId, MEDIA_ID to mediaId) != null

    override suspend fun writeMedia(tripId: String, mediaId: String, source: File) = upload(
        source, "$mediaId.jpg", "image/jpeg", tripFolder(tripId, "media"),
        { true }, KIND to MEDIA, TRIP to tripId, MEDIA_ID to mediaId,
    )

    override suspend fun writeOriginal(tripId: String, mediaId: String, ext: String, source: File) = upload(
        source, "$mediaId.$ext", "application/octet-stream", tripFolder(tripId, "originals"),
        mayContinueOriginal, KIND to ORIGINAL, TRIP to tripId, MEDIA_ID to mediaId,
    )

    override suspend fun readMedia(tripId: String, mediaId: String, target: File) =
        download(find(KIND to MEDIA, TRIP to tripId, MEDIA_ID to mediaId), target)

    override suspend fun readOriginal(tripId: String, mediaId: String, ext: String, target: File) =
        download(find(KIND to ORIGINAL, TRIP to tripId, MEDIA_ID to mediaId), target)

    private fun content(file: DriveFile) =
        Request.Builder().url(api.url("drive/v3/files/${file.id}", "alt" to "media"))

    private suspend fun download(file: DriveFile?, target: File): Boolean {
        if (file == null) return false
        return api.send(content(file), accept = setOf(200, 404), download = true) { response ->
            if (response.code == 404) return@send false
            val digest = response.saveTo(target, "MD5")
            if (file.md5Checksum != null && digest != file.md5Checksum) throw SyncException(Problem.CORRUPT)
            true
        }
    }

    /** A file only counts as uploaded when Drive reports the digest of what we sent. */
    private suspend fun confirm(file: DriveFile, digest: String) {
        if (file.md5Checksum != digest) {
            // Our own damaged upload: to the bin, so that it is not taken for the real one.
            val trash = buildJsonObject { put("trashed", true) }.toString().toRequestBody(jsonType)
            api.send(Request.Builder().url(api.url("drive/v3/files/${file.id}")).patch(trash)) {}
            throw SyncException(Problem.CORRUPT)
        }
        index().add(file)
    }

    private sealed interface Progress {
        class Offset(val value: Long) : Progress
        class Done(val file: DriveFile) : Progress
        data object Expired : Progress
    }

    private fun progress(response: Response): Progress = when (response.code) {
        200, 201 -> Progress.Done(with(api) { response.parse<DriveFile>() })
        // 308 "resume incomplete": Range says how much arrived, and its absence means nothing.
        308 -> Progress.Offset(response.header("Range")?.substringAfterLast('-')?.toLongOrNull()?.plus(1) ?: 0)
        else -> Progress.Expired
    }

    private suspend fun upload(
        source: File,
        name: String,
        mime: String,
        parent: String,
        mayContinue: () -> Boolean,
        vararg properties: Pair<String, String>,
    ) {
        val size = source.length()
        val digest = source.digest("MD5")
        // A session ends in the folder and account it was opened for: one deleted meanwhile, or
        // that of another account, must not receive the rest.
        val mark = "$digest:$parent"
        val key = "driveUpload:" + properties.joinToString("/") { it.second }
        var expired = 0
        while (true) {
            if (!mayContinue()) throw SyncException(Problem.WAITING_WIFI)
            val saved = sessions.load(key)?.split(' ', limit = 2)?.takeIf { it.size == 2 && it[0] == mark }
            var session = saved?.get(1)
            var state: Progress
            if (session != null) {
                val ask = Request.Builder().url(session).header("Content-Range", "bytes */$size")
                    .put(ByteArray(0).toRequestBody())
                state = api.send(ask, SESSION_ANSWERS) { progress(it) }
            } else {
                val url = api.url("upload/drive/v3/files", "uploadType" to "resumable", "fields" to DriveApi.FIELDS)
                val start = Request.Builder().url(url)
                    .header("X-Upload-Content-Type", mime)
                    .header("X-Upload-Content-Length", size.toString())
                    .post(metadata(name, parent, *properties).toRequestBody(jsonType))
                session = api.send(start) { response ->
                    // The token travels to this address: it has to be the API itself.
                    response.header("Location")?.let { response.request.url.resolve(it) }
                        ?.takeIf { it.host == api.base.host && it.scheme == api.base.scheme }?.toString()
                        ?: throw SyncException(Problem.NOT_OUR_SERVER)
                }
                sessions.save(key, "$mark $session")
                state = Progress.Offset(0)
            }
            var stuck = 0
            while (state is Progress.Offset) {
                if (!mayContinue()) throw SyncException(Problem.WAITING_WIFI)
                val offset = state.value.coerceIn(0, size)
                currentCoroutineContext()[SentBytes]?.at?.invoke(offset)
                val length = minOf(chunkBytes.toLong(), size - offset)
                if (length == 0L) {
                    state = Progress.Expired
                    break
                }
                val put = Request.Builder().url(session)
                    .header("Content-Range", "bytes $offset-${offset + length - 1}/$size")
                    .put(SliceBody(source, offset, length))
                state = api.send(put, SESSION_ANSWERS) { progress(it) }
                if (state is Progress.Offset && state.value <= offset && ++stuck > 3) {
                    throw SyncException(Problem.SERVER_ERROR)
                }
            }
            if (state is Progress.Done) {
                sessions.save(key, "")
                confirm(state.file, digest)
                return
            }
            sessions.save(key, "")
            if (++expired > 2) throw SyncException(Problem.SERVER_ERROR)
        }
    }

    private fun metadata(name: String, parent: String, vararg properties: Pair<String, String>) =
        buildJsonObject {
            put("name", name)
            put("parents", buildJsonArray { add(parent) })
            putJsonObject("appProperties") {
                put(APP, APP_VALUE)
                put(FAMILY, family.id)
                properties.forEach { put(it.first, it.second) }
            }
        }.toString()

    private suspend fun tripFolder(tripId: String, leaf: String): String {
        val root = folder("root", "CarlosTravels", null)
        val trips = folder("trips", "trips", root)
        val trip = folder("trip", tripId, trips, TRIP to tripId)
        return folder(leaf, leaf, trip, TRIP to tripId)
    }

    private suspend fun folder(
        role: String,
        name: String,
        parent: String?,
        vararg more: Pair<String, String>,
    ): String {
        val properties = arrayOf(KIND to FOLDER, ROLE to role, *more)
        find(*properties)?.let { return it.id }
        val metadata = buildJsonObject {
            put("name", name)
            put("mimeType", FOLDER_TYPE)
            if (parent != null) putJsonArray("parents") { add(parent) }
            // Too long for a property, and needed to recover the family on a new phone.
            if (role == "root") put("description", family.name)
            putJsonObject("appProperties") {
                put(APP, APP_VALUE)
                put(FAMILY, family.id)
                properties.forEach { put(it.first, it.second) }
            }
        }.toString()
        val url = api.url("drive/v3/files", "fields" to DriveApi.FIELDS)
        val created = api.send(Request.Builder().url(url).post(metadata.toRequestBody(jsonType))) {
            with(api) { it.parse<DriveFile>() }
        }
        // Another phone may have created it at the same moment: everyone keeps the oldest.
        val query = "trashed = false and ${has(APP, APP_VALUE)} and ${has(FAMILY, family.id)} and " +
            properties.joinToString(" and ") { has(it.first, it.second) }
        val all = api.list(query)
        index().addAll((all + created).distinctBy { it.id }.filter { new -> index().none { it.id == new.id } })
        return find(*properties)?.id ?: created.id
    }

    private fun md5(bytes: ByteArray) =
        MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        private const val APP = "app"
        private const val APP_VALUE = "carlostravels"
        private const val FAMILY = "familyId"
        private const val KIND = "kind"
        private const val TRIP = "tripId"
        private const val DEVICE = "deviceId"
        private const val SEQ = "seq"
        private const val MEDIA_ID = "mediaId"
        private const val ROLE = "folder"
        private const val BATCH = "batch"
        private const val MEDIA = "media"
        private const val ORIGINAL = "original"
        private const val FOLDER = "folder"
        private const val FOLDER_TYPE = "application/vnd.google-apps.folder"
        private const val CHUNK = 8 * 1024 * 1024
        private val SESSION_ANSWERS = setOf(200, 201, 308, 404, 410)

        private fun quoted(value: String) = "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'"

        private fun has(key: String, value: String) =
            "appProperties has { key=${quoted(key)} and value=${quoted(value)} }"

        /** The families that already have something in this Drive, with their names. */
        suspend fun families(api: DriveApi): List<Family> =
            api.list("trashed = false and ${has(APP, APP_VALUE)} and ${has(ROLE, "root")}")
                .sortedBy { it.createdTime }
                .mapNotNull { file ->
                    val id = file.appProperties[FAMILY] ?: return@mapNotNull null
                    Family(id, file.description ?: return@mapNotNull null)
                }
                .distinctBy { it.id }
    }
}
