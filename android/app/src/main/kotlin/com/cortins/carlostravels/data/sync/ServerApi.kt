package com.cortins.carlostravels.data.sync

import java.io.IOException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

@Serializable
data class ServerInfo(
    val service: String,
    val apiVersion: Int,
    val minApiVersion: Int,
    val maxBatchBytes: Long,
    val maxChunkBytes: Long,
)

@Serializable
data class Paired(val token: String, val familyId: String, val familyName: String)

@Serializable
data class ServerFamily(
    val familyId: String,
    val name: String,
    val usedBytes: Long,
    val quotaBytes: Long,
    val historyId: String,
)

@Serializable
data class ServerDevice(
    val deviceId: String,
    val name: String,
    val createdAt: Long = 0,
    val lastSeenAt: Long = 0,
    val revokedAt: Long? = null,
    val current: Boolean = false,
)

@Serializable
data class ServerInvite(val code: String, val expiresAt: Long)

@Serializable
private data class Devices(val devices: List<ServerDevice>)

/** The HTTP API of server/openapi.yaml. [token] is sent only to [base] and is never logged. */
class ServerApi(
    private val base: HttpUrl,
    private val client: OkHttpClient,
    private val token: String? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }

    internal fun request(vararg segments: String, query: Map<String, String> = emptyMap()): Request.Builder {
        val url = base.newBuilder()
        segments.forEach { url.addPathSegment(it) }
        query.forEach { (name, value) -> url.addQueryParameter(name, value) }
        val builder = Request.Builder().url(url.build())
        if (token != null) builder.header("Authorization", "Bearer $token")
        return builder
    }

    internal suspend fun <T> exchange(request: Request.Builder, read: (Response) -> T): T =
        client.exchange(request.build(), read)

    /** The body of a successful answer; anything else becomes the matching problem. */
    internal fun <T> Response.parse(serializer: KSerializer<T>): T {
        if (code != 200 && code != 201) fail()
        return try {
            json.decodeFromString(serializer, body.string())
        } catch (e: IllegalArgumentException) {
            throw SyncException(Problem.NOT_OUR_SERVER, e)
        }
    }

    internal fun Response.errorBody(): JsonObject? = try {
        Json.parseToJsonElement(peekBody(4096).string()).jsonObject
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IOException) {
        null
    }

    internal fun Response.fail(): Nothing {
        val error = errorBody()?.get("error")?.jsonPrimitive?.contentOrNull
        if (error == "cursor_reset") throw CursorReset()
        throw SyncException(
            when (error) {
                "unauthorized" -> Problem.UNAUTHORIZED
                "invalid_invitation" -> Problem.BAD_CODE
                "bad_request" -> Problem.BAD_REQUEST
                "rate_limited", "too_many_invitations", "too_many_uploads" -> Problem.RATE_LIMITED
                "family_exists" -> Problem.FAMILY_EXISTS
                "device_exists" -> Problem.DEVICE_EXISTS
                "too_many_devices" -> Problem.TOO_MANY_DEVICES
                "quota_exceeded", "disk_full" -> Problem.NO_SPACE
                "too_large" -> Problem.TOO_LARGE
                "conflict" -> Problem.CONFLICT
                "checksum_mismatch" -> Problem.CORRUPT
                "forbidden" -> Problem.PERMISSION_DENIED
                "internal", "interrupted" -> Problem.SERVER_ERROR
                // HEAD answers carry no body.
                null -> when {
                    code == 401 && request.method == "HEAD" -> Problem.UNAUTHORIZED
                    code == 413 -> Problem.TOO_LARGE
                    code >= 500 -> Problem.SERVER_ERROR
                    else -> Problem.NOT_OUR_SERVER
                }
                else -> Problem.SERVER_ERROR
            },
        )
    }

    /** Also what "Probar conexión" asks first: is this the right kind of server? */
    suspend fun info(): ServerInfo = exchange(request("v1", "info")) { response ->
        if (response.code == 404) throw SyncException(Problem.NOT_OUR_SERVER)
        val info = response.parse(ServerInfo.serializer())
        if (info.service != "carlostravels") throw SyncException(Problem.NOT_OUR_SERVER)
        if (info.minApiVersion > API_VERSION) throw SyncException(Problem.APP_TOO_OLD)
        info
    }

    suspend fun pair(
        code: String,
        deviceId: String,
        deviceName: String,
        familyId: String?,
        familyName: String?,
    ): Paired {
        val body = buildJsonObject {
            put("code", code)
            put("deviceId", deviceId)
            put("deviceName", deviceName)
            if (familyId != null) put("familyId", familyId)
            if (familyName != null) put("familyName", familyName)
        }
        return exchange(request("v1", "pair").post(body.body())) { it.parse(Paired.serializer()) }
    }

    suspend fun family(): ServerFamily = exchange(request("v1", "family")) { it.parse(ServerFamily.serializer()) }

    suspend fun invite(): ServerInvite =
        exchange(request("v1", "invites").post(ByteArray(0).toRequestBody())) { it.parse(ServerInvite.serializer()) }

    suspend fun devices(): List<ServerDevice> =
        exchange(request("v1", "devices")) { it.parse(Devices.serializer()).devices }

    suspend fun revoke(deviceId: String) {
        exchange(request("v1", "devices", deviceId).delete()) {
            if (it.code != 204 && it.code != 404) it.run { fail() }
        }
    }

    internal fun JsonObject.body(): RequestBody = toString().toRequestBody(jsonType)

    internal fun JsonObject.long(name: String): Long? = this[name]?.jsonPrimitive?.longOrNull

    private companion object {
        const val API_VERSION = 1
    }
}
