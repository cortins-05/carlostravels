package com.cortins.carlostravels.data.sync

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

/**
 * The client both transports use. Certificates are checked by the system, as always: there is no
 * way to turn that off. No call has a total limit, only a limit on silence, so a slow roaming
 * connection still finishes.
 */
fun syncHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    // A redirect from a mailbox is never right: it is a captive portal or a wrong address.
    .followRedirects(false)
    .followSslRedirects(false)
    .build()

internal val jsonType = "application/json; charset=utf-8".toMediaType()
internal val binaryType = "application/octet-stream".toMediaType()

internal fun networkProblem(e: IOException): SyncException = when {
    e is SyncException -> e
    e is UnknownHostException -> SyncException(Problem.BAD_ADDRESS, e)
    e is SSLPeerUnverifiedException -> SyncException(Problem.BAD_CERTIFICATE, e)
    e is SSLHandshakeException && generateSequence(e.cause) { it.cause }.any { it is CertificateException } ->
        SyncException(Problem.BAD_CERTIFICATE, e)
    else -> SyncException(Problem.UNREACHABLE, e)
}

/** Runs one request; cancelling the coroutine cancels it. [read] consumes the response. */
internal suspend fun <T> OkHttpClient.exchange(request: Request, read: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) =
                    continuation.resumeWithException(networkProblem(e))

                override fun onResponse(call: Call, response: Response) {
                    try {
                        continuation.resume(response.use(read))
                    } catch (e: CursorReset) {
                        continuation.resumeWithException(e)
                    } catch (e: IOException) {
                        continuation.resumeWithException(networkProblem(e))
                    } catch (e: RuntimeException) {
                        continuation.resumeWithException(e)
                    }
                }
            },
        )
    }

/** [length] bytes of a file from [offset], streamed. */
internal class SliceBody(private val file: File, private val offset: Long, private val length: Long) : RequestBody() {
    override fun contentType() = binaryType

    override fun contentLength() = length

    override fun writeTo(sink: BufferedSink) {
        RandomAccessFile(file, "r").use { source ->
            source.seek(offset)
            val buffer = ByteArray(64 * 1024)
            var left = length
            while (left > 0) {
                val count = source.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (count < 0) throw IOException("File shrank")
                sink.write(buffer, 0, count)
                left -= count
            }
        }
    }
}

/** Writes the body to [target] and returns its digest. A full disk is told apart from a cut line. */
internal fun Response.saveTo(target: File, algorithm: String): String {
    val digest = MessageDigest.getInstance(algorithm)
    fun <T> local(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw SyncException(Problem.PHONE_FULL, e)
    }
    local { target.parentFile?.mkdirs(); FileOutputStream(target) }.use { output ->
        val input = body.byteStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            local { output.write(buffer, 0, count) }
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().toHex()
}

internal fun File.digest(algorithm: String): String {
    val digest = MessageDigest.getInstance(algorithm)
    inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().toHex()
}

internal fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
