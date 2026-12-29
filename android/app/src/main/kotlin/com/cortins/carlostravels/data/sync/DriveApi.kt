package com.cortins.carlostravels.data.sync

import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Short lived access tokens for the family's Google account. They are never stored by the app. */
interface TokenProvider {
    /** Throws [SyncException] with [Problem.SIGN_IN_NEEDED] when a person has to agree first. */
    suspend fun token(): String

    /** Forgets a token that the API no longer accepts. */
    suspend fun invalidate(token: String)
}

@Serializable
data class DriveFile(
    val id: String,
    val name: String = "",
    val size: String? = null,
    val md5Checksum: String? = null,
    val createdTime: String = "",
    val appProperties: Map<String, String> = emptyMap(),
    val description: String? = null,
    val trashed: Boolean = false,
)

@Serializable
private data class FileList(val nextPageToken: String? = null, val files: List<DriveFile> = emptyList())

private sealed interface Outcome<out T> {
    class Done<T>(val value: T) : Outcome<T>
    class Failed(val problem: Problem, val retry: Boolean, val expired: Boolean = false) : Outcome<Nothing>
}

/** Drive API v3 over REST, with the retries its documentation asks for. */
class DriveApi(
    private val client: OkHttpClient,
    private val tokens: TokenProvider,
    val base: HttpUrl = "https://www.googleapis.com/".toHttpUrl(),
    private val backoffMillis: Long = 1000,
) {
    internal val json = Json { ignoreUnknownKeys = true }

    // Only a download may be sent elsewhere; OkHttp drops the token when the host changes.
    private val downloads = client.newBuilder().followRedirects(true).followSslRedirects(false).build()

    internal fun url(path: String, vararg query: Pair<String, String>): HttpUrl {
        val url = base.newBuilder().addPathSegments(path)
        query.forEach { url.addQueryParameter(it.first, it.second) }
        return url.build()
    }

    /**
     * Sends a request with a token. An expired token is renewed once; rate limits and server
     * errors are retried with growing pauses. [accept] lists the statuses [read] understands.
     */
    internal suspend fun <T> send(
        request: Request.Builder,
        accept: Set<Int> = setOf(200, 201),
        download: Boolean = false,
        read: (Response) -> T,
    ): T {
        var renewed = false
        var attempt = 0
        while (true) {
            val token = tokens.token()
            val built = request.header("Authorization", "Bearer $token").build()
            val outcome: Outcome<T> = (if (download) downloads else client).exchange(built) { response ->
                if (response.code in accept) Outcome.Done(read(response)) else failure(response)
            }
            when (outcome) {
                is Outcome.Done -> return outcome.value
                is Outcome.Failed -> {
                    if (outcome.expired && !renewed) {
                        renewed = true
                        tokens.invalidate(token)
                        continue
                    }
                    if (!outcome.retry || ++attempt > RETRIES) throw SyncException(outcome.problem)
                    delay(backoffMillis * (1L shl (attempt - 1)) + Random.nextLong(backoffMillis + 1))
                }
            }
        }
    }

    private fun failure(response: Response): Outcome.Failed {
        val error = try {
            Json.parseToJsonElement(response.peekBody(8192).string()).jsonObject["error"] as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
        val reason = ((error?.get("errors") as? JsonArray)?.firstOrNull() as? JsonObject)
            ?.get("reason")?.jsonPrimitive?.contentOrNull
        val message = error?.get("message")?.jsonPrimitive?.contentOrNull.orEmpty()
        val code = response.code
        return when {
            code >= 500 -> Outcome.Failed(Problem.SERVER_ERROR, retry = true)
            code == 429 -> Outcome.Failed(Problem.RATE_LIMITED, retry = true)
            // Not Google's answer at all.
            error == null -> Outcome.Failed(Problem.NOT_OUR_SERVER, retry = false)
            code == 401 -> Outcome.Failed(Problem.SIGN_IN_NEEDED, retry = false, expired = true)
            reason == "userRateLimitExceeded" || reason == "rateLimitExceeded" ->
                Outcome.Failed(Problem.RATE_LIMITED, retry = true)
            reason == "dailyLimitExceeded" -> Outcome.Failed(Problem.RATE_LIMITED, retry = false)
            reason == "storageQuotaExceeded" -> Outcome.Failed(Problem.NO_SPACE, retry = false)
            reason == "accessNotConfigured" || "has not been used" in message || "is disabled" in message ->
                Outcome.Failed(Problem.API_DISABLED, retry = false)
            code == 403 -> Outcome.Failed(Problem.PERMISSION_DENIED, retry = false)
            else -> Outcome.Failed(Problem.SERVER_ERROR, retry = false)
        }
    }

    internal inline fun <reified T> Response.parse(): T = try {
        json.decodeFromString(body.string())
    } catch (e: IllegalArgumentException) {
        throw SyncException(Problem.NOT_OUR_SERVER, e)
    }

    /** Every page of the files matching [query]. */
    suspend fun list(query: String): List<DriveFile> {
        val files = mutableListOf<DriveFile>()
        var page: String? = null
        do {
            val parameters = buildList {
                add("q" to query)
                add("spaces" to "drive")
                add("pageSize" to "1000")
                add("fields" to "nextPageToken,files($FIELDS,description)")
                page?.let { add("pageToken" to it) }
            }
            val result = send(Request.Builder().url(url("drive/v3/files", *parameters.toTypedArray()))) {
                it.parse<FileList>()
            }
            files += result.files
            page = result.nextPageToken
        } while (page != null)
        return files
    }

    /** Null when there is no such file. */
    suspend fun file(id: String): DriveFile? = send(
        Request.Builder().url(url("drive/v3/files/$id", "fields" to "$FIELDS,trashed")),
        accept = setOf(200, 404),
    ) { if (it.code == 404) null else it.parse<DriveFile>() }

    /** The account the token belongs to, to check that every phone uses the family's one. */
    suspend fun account(): String? = send(
        Request.Builder().url(url("drive/v3/about", "fields" to "user(emailAddress)")),
    ) {
        (it.parse<JsonObject>()["user"] as? JsonObject)?.get("emailAddress")?.jsonPrimitive?.contentOrNull
    }

    internal companion object {
        const val FIELDS = "id,name,size,md5Checksum,createdTime,appProperties"
        const val RETRIES = 5
    }
}
