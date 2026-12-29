package com.cortins.carlostravels.connection

import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.Headers.Companion.headersOf
import okio.Buffer

/**
 * A stand-in for the part of Drive API v3 the app uses, following Google's documentation. It is
 * not Google: what only the real service can show is listed in docs/google-drive.md.
 */
class FakeDrive : Dispatcher(), AutoCloseable {
    class Item(
        val id: String,
        val name: String,
        val properties: Map<String, String>,
        val description: String?,
        val created: Int,
        var content: ByteArray = ByteArray(0),
        var folder: Boolean = false,
        @Volatile var trashed: Boolean = false,
        val parent: String? = null,
        /** The account whose Drive it is in. */
        val owner: String = DEFAULT_ACCOUNT,
    )

    /** Whose each token is, when a test has several accounts. */
    val accounts = ConcurrentHashMap<String, String>()

    /** The account of the request being answered. */
    private val account = ThreadLocal.withInitial { DEFAULT_ACCOUNT }

    fun accountOf(email: String): String = "token-of-$email".also {
        validTokens += it
        accounts[it] = email
    }

    private class Session(val metadata: JsonObject, val size: Int) {
        val data = Buffer()
    }

    val files: MutableMap<String, Item> = Collections.synchronizedMap(linkedMapOf())
    private val sessions = ConcurrentHashMap<String, Session>()
    private val counter = AtomicInteger()
    private val server = MockWebServer()

    val validTokens: MutableSet<String> = ConcurrentHashMap.newKeySet<String>().apply { add("token-1") }
    val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** Answers given, in order, instead of the next requests: status to error reason. */
    val failures: MutableList<Pair<Int, String>> = Collections.synchronizedList(mutableListOf())

    @Volatile var pageSize = 1000
    @Volatile var full = false
    @Volatile var apiDisabled = false

    /** Makes two phones look before either has created anything. */
    @Volatile var slowListMillis = 0L

    /** The connection drops after this many pieces of resumable uploads; -1 means never. */
    @Volatile var dropAfterPieces = -1
    val pieces = AtomicInteger()

    /** Called as each piece arrives. */
    @Volatile var onPiece: () -> Unit = {}

    init {
        server.dispatcher = this
        server.start()
    }

    val url get() = server.url("/")

    override fun close() = server.close()

    private fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code)
        .headers(headersOf("Content-Type", "application/json")).body(body).build()

    private fun error(code: Int, reason: String) = json(
        """{"error":{"code":$code,"message":"$reason","errors":[{"reason":"$reason"}]}}""", code,
    )

    private fun md5(bytes: ByteArray) =
        MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun describe(item: Item) = buildJsonObject {
        put("id", item.id)
        put("name", item.name)
        put("createdTime", "2026-10-09T00:00:%09d".format(item.created))
        put("trashed", gone(item))
        item.description?.let { put("description", it) }
        if (!item.folder) {
            put("size", item.content.size.toString())
            put("md5Checksum", md5(item.content))
        }
        putJsonObject("appProperties") { item.properties.forEach { put(it.key, it.value) } }
    }

    private fun create(metadata: JsonObject, content: ByteArray): Item {
        val number = counter.incrementAndGet()
        val item = Item(
            id = "file$number",
            name = metadata["name"]!!.jsonPrimitive.content,
            properties = metadata["appProperties"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content },
            description = metadata["description"]?.jsonPrimitive?.content,
            created = number,
            content = content,
            parent = metadata["parents"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.content,
            folder = metadata["mimeType"]?.jsonPrimitive?.content == "application/vnd.google-apps.folder",
            owner = account.get(),
        )
        // Drive's own limit for each property.
        check(item.properties.all { (it.key + it.value).toByteArray().size <= 124 })
        metadata["parents"]?.jsonArray?.forEach { check(it.jsonPrimitive.content in files) }
        files[item.id] = item
        return item
    }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        requests += "${request.method} $path"
        val token = request.headers["Authorization"]?.removePrefix("Bearer ")
        if (token !in validTokens) return error(401, "authError")
        synchronized(failures) {
            if (failures.isNotEmpty()) failures.removeAt(0).let { return error(it.first, it.second) }
        }
        if (apiDisabled) return error(403, "accessNotConfigured")
        val body = request.body?.toByteArray() ?: ByteArray(0)
        account.set(accounts[token] ?: DEFAULT_ACCOUNT)
        return when {
            path == "/drive/v3/about" -> json("""{"user":{"emailAddress":"${account.get()}"}}""")
            path == "/drive/v3/files" && request.method == "GET" -> list(request)
            path == "/drive/v3/files" -> json(describe(create(parse(body), ByteArray(0))).toString())
            path.startsWith("/drive/v3/files/") -> one(request, path.substringAfterLast('/'), body)
            path == "/upload/drive/v3/files" && request.url.queryParameter("uploadType") == "multipart" ->
                multipart(request, body)
            path == "/upload/drive/v3/files" -> start(request, body)
            path.startsWith("/session/") -> piece(request, path.substringAfterLast('/'), body)
            else -> error(404, "notFound")
        }
    }

    /** What is inside a folder in the bin is in the bin too. */
    fun gone(item: Item): Boolean = item.trashed || item.parent?.let(files::get)?.let(::gone) == true

    private fun parse(bytes: ByteArray) = Json.parseToJsonElement(bytes.decodeToString()).jsonObject

    private fun list(request: RecordedRequest): MockResponse {
        if (slowListMillis > 0) Thread.sleep(slowListMillis)
        val query = request.url.queryParameter("q")!!
        val wanted = Regex("key='([^']*)' and value='([^']*)'").findAll(query)
            .associate { it.groupValues[1] to it.groupValues[2] }
        val found = synchronized(files) {
            files.values.filter { file ->
                file.owner == account.get() && !gone(file) && wanted.all { file.properties[it.key] == it.value }
            }
        }
        val from = request.url.queryParameter("pageToken")?.toInt() ?: 0
        val page = found.drop(from).take(pageSize)
        return json(
            buildJsonObject {
                putJsonArray("files") { page.forEach { add(describe(it)) } }
                if (from + page.size < found.size) put("nextPageToken", (from + page.size).toString())
            }.toString(),
        )
    }

    private fun one(request: RecordedRequest, id: String, body: ByteArray): MockResponse {
        val item = files[id]?.takeIf { it.owner == account.get() } ?: return error(404, "notFound")
        if (request.method == "PATCH") {
            item.trashed = parse(body)["trashed"]?.jsonPrimitive?.content == "true"
        }
        return if (request.url.queryParameter("alt") == "media") {
            MockResponse.Builder().body(Buffer().write(item.content)).build()
        } else {
            json(describe(item).toString())
        }
    }

    private fun multipart(request: RecordedRequest, body: ByteArray): MockResponse {
        if (full) return error(403, "storageQuotaExceeded")
        val boundary = request.headers["Content-Type"]!!.substringAfter("boundary=")
        val parts = body.toString(Charsets.ISO_8859_1).split("--$boundary").drop(1).dropLast(1).map {
            it.substringAfter("\r\n\r\n").removeSuffix("\r\n").toByteArray(Charsets.ISO_8859_1)
        }
        check(parts.size == 2)
        return json(describe(create(parse(parts[0]), parts[1])).toString())
    }

    private fun start(request: RecordedRequest, body: ByteArray): MockResponse {
        if (full) return error(403, "storageQuotaExceeded")
        val id = "s${counter.incrementAndGet()}"
        sessions[id] = Session(parse(body), request.headers["X-Upload-Content-Length"]!!.toInt())
        return MockResponse.Builder().headers(headersOf("Location", url.resolve("/session/$id").toString())).build()
    }

    private fun piece(request: RecordedRequest, id: String, body: ByteArray): MockResponse {
        val session = sessions[id] ?: return error(404, "notFound")
        val range = request.headers["Content-Range"]!!.removePrefix("bytes ")
        synchronized(session) {
            if (!range.startsWith("*")) {
                if (dropAfterPieces >= 0 && pieces.get() >= dropAfterPieces) {
                    return MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
                }
                pieces.incrementAndGet()
                onPiece()
                val from = range.substringBefore('-').toLong()
                if (from == session.data.size) session.data.write(body)
            }
            if (session.data.size.toInt() == session.size) {
                sessions.remove(id)
                return json(describe(create(session.metadata, session.data.readByteArray())).toString())
            }
            val have = session.data.size
            val headers = if (have > 0) headersOf("Range", "bytes=0-${have - 1}") else headersOf()
            return MockResponse.Builder().code(308).headers(headers).build()
        }
    }

    /** Sessions live for a week; this is what happens afterwards. */
    fun forgetSessions() = sessions.clear()

    companion object {
        const val DEFAULT_ACCOUNT = "familia@example.org"
    }
}
