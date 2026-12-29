package com.cortins.carlostravels.connection

import com.cortins.carlostravels.data.sync.BatchRef
import com.cortins.carlostravels.data.sync.CursorReset
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.data.sync.ServerApi
import com.cortins.carlostravels.data.sync.ServerTransport
import com.cortins.carlostravels.data.sync.SyncException
import com.cortins.carlostravels.data.sync.syncHttpClient
import com.cortins.carlostravels.domain.ServerAddress
import java.io.File
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Every answer the API can give, one by one, scripted. */
class ServerTransportTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()
    private val ref = BatchRef("trip", "device", 1)

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun api() = ServerApi(server.url("/"), syncHttpClient(), "secret-token")

    private fun transport(mayContinue: () -> Boolean = { true }, chunk: Long = 4) =
        ServerTransport(api(), mayContinue, chunk)

    private fun answer(code: Int, body: String = "", vararg headers: String) = server.enqueue(
        MockResponse.Builder().code(code).headers(headersOf(*headers)).body(body).build(),
    )

    private fun error(code: Int, error: String, extra: String = "") =
        answer(code, """{"error":"$error","message":"m"$extra}""")

    private fun info(max: Long = 8_388_608) = answer(
        200,
        """{"service":"carlostravels","apiVersion":1,"minApiVersion":1,"maxBatchBytes":$max,"maxChunkBytes":67108864}""",
    )

    private fun upload(offset: Long, size: Long = 10, complete: Boolean = false, code: Int = 200) =
        answer(code, """{"uploadId":"u1","offset":$offset,"size":$size,"complete":$complete}""")

    private fun file() = folder.newFile().apply { writeText("0123456789") }

    private fun problem(block: suspend () -> Unit): Problem? = try {
        runBlocking { block() }
        null
    } catch (e: SyncException) {
        e.problem
    }

    private fun requests() = List(server.requestCount) { server.takeRequest() }

    @Test
    fun `a batch is stored with 201 and was already there with 200`() = runBlocking {
        answer(201, """{"created":true}""")
        answer(200, """{"created":false}""")
        transport().writeBatch(ref, "{}")
        transport().writeBatch(ref, "{}")
        val request = server.takeRequest()
        assertEquals("/v1/trips/trip/batches/device/1", request.url.encodedPath)
        assertEquals("Bearer secret-token", request.headers["Authorization"])
    }

    @Test
    fun `each refusal is told apart`() {
        val cases = listOf(
            Triple(401, "unauthorized", Problem.UNAUTHORIZED),
            Triple(403, "forbidden", Problem.PERMISSION_DENIED),
            Triple(409, "conflict", Problem.CONFLICT),
            Triple(413, "too_large", Problem.TOO_LARGE),
            Triple(429, "rate_limited", Problem.RATE_LIMITED),
            Triple(507, "quota_exceeded", Problem.NO_SPACE),
            Triple(507, "disk_full", Problem.NO_SPACE),
            Triple(500, "internal", Problem.SERVER_ERROR),
        )
        for ((code, name, expected) in cases) {
            error(code, name)
            assertEquals(name, expected, problem { transport().writeBatch(ref, "{}") })
        }
    }

    @Test
    fun `what a captive portal or another website answers is never a success`() {
        val page = "<html>Accept the terms</html>"
        answer(200, page)
        assertEquals(Problem.NOT_OUR_SERVER, problem { transport().writeBatch(ref, "{}") })
        answer(200, page)
        assertEquals(Problem.NOT_OUR_SERVER, problem { transport().hasMedia("t", "m") })
        answer(200, page)
        assertEquals(Problem.NOT_OUR_SERVER, problem { transport().readMedia("t", "m", folder.newFile()) })
        answer(200, page)
        assertEquals(Problem.NOT_OUR_SERVER, problem { transport().pull("") })
        answer(200, page)
        assertEquals(Problem.NOT_OUR_SERVER, problem { api().info() })
        answer(302, "", "Location", "http://portal.hotel/login")
        assertEquals(Problem.NOT_OUR_SERVER, problem { api().family() })
        answer(404, "Not found")
        assertEquals(Problem.NOT_OUR_SERVER, problem { api().info() })
        answer(200, """{"service":"other","apiVersion":1,"minApiVersion":1,"maxBatchBytes":1,"maxChunkBytes":1}""")
        assertEquals(Problem.NOT_OUR_SERVER, problem { api().info() })
    }

    @Test
    fun `a newer server asks for a newer app`() {
        answer(200, """{"service":"carlostravels","apiVersion":3,"minApiVersion":2,"maxBatchBytes":1,"maxChunkBytes":1}""")
        assertEquals(Problem.APP_TOO_OLD, problem { api().info() })
    }

    @Test
    fun `404 means not there yet`() = runBlocking {
        answer(404)
        assertFalse(transport().hasMedia("t", "m"))
        answer(404)
        assertFalse(transport().hasOriginal("t", "m", "jpg"))
        error(404, "not_found")
        assertFalse(transport().readOriginal("t", "m", "jpg", folder.newFile()))
    }

    @Test
    fun `a download that does not match its digest is refused`() {
        answer(200, "damaged", "X-Content-SHA256", "00".repeat(32))
        assertEquals(Problem.CORRUPT, problem { transport().readMedia("t", "m", folder.newFile()) })
    }

    @Test
    fun `an upload goes in pieces and continues where the server says`() = runBlocking {
        info()
        upload(0, code = 201)
        upload(4)
        error(409, "wrong_offset", ""","offset":8""")
        upload(10, complete = true)
        transport().writeOriginal("t", "m", "jpg", file())
        val sent = requests().filter { it.method == "PATCH" }
        assertEquals(listOf("0", "4", "8"), sent.map { it.headers["Upload-Offset"] })
        assertEquals(listOf("0123", "4567", "89"), sent.map { it.body!!.utf8() })
    }

    @Test
    fun `an upload that expired, is busy or arrived damaged is declared again`() = runBlocking {
        for ((code, name) in listOf(404 to "not_found", 409 to "upload_busy", 422 to "checksum_mismatch")) {
            info()
            upload(0, code = 201)
            error(code, name)
            upload(10, complete = true)
            assertNull(name, problem { transport(chunk = 100).writeOriginal("t", "m", "jpg", file()) })
        }
    }

    @Test
    fun `a file damaged twice is given up`() {
        info()
        repeat(2) {
            upload(0, code = 201)
            error(422, "checksum_mismatch")
        }
        upload(0, code = 201)
        assertEquals(Problem.CORRUPT, problem { transport(chunk = 100).writeOriginal("t", "m", "jpg", file()) })
    }

    @Test
    fun `an upload that never advances is given up and left for later`() {
        info()
        upload(0, code = 201)
        repeat(8) { upload(0) }
        assertEquals(Problem.SERVER_ERROR, problem { transport().writeOriginal("t", "m", "jpg", file()) })
    }

    @Test
    fun `quota and conflict when declaring a file`() {
        info()
        error(507, "quota_exceeded")
        assertEquals(Problem.NO_SPACE, problem { transport().writeOriginal("t", "m", "jpg", file()) })
        info()
        error(409, "conflict")
        assertEquals(Problem.CONFLICT, problem { transport().writeOriginal("t", "m", "jpg", file()) })
        info()
        error(409, "conflict")
        // A different reduced copy of the same picture is already there: fine.
        assertNull(problem { transport().writeMedia("t", "m", file()) })
    }

    @Test
    fun `leaving wifi stops an original between pieces`() {
        info()
        upload(0, code = 201)
        upload(4)
        var pieces = 0
        val wifi = { pieces++ < 2 }
        assertEquals(Problem.WAITING_WIFI, problem { transport(wifi).writeOriginal("t", "m", "jpg", file()) })
    }

    @Test
    fun `a forgotten cursor is its own signal`() {
        error(410, "cursor_reset")
        val failure = runCatching { runBlocking { transport().pull("1.5") } }.exceptionOrNull()
        assertTrue(failure is CursorReset)
    }

    @Test
    fun `a connection cut while answering is a network problem, not a success`() {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        assertEquals(Problem.UNREACHABLE, problem { transport().writeBatch(ref, "{}") })
    }

    @Test
    fun `addresses are tidied up, and only https with a domain is taken`() {
        fun tidy(typed: String) = ServerAddress.normalise(typed)
        assertEquals("https://casa.midominio.es", tidy("  Casa.MiDominio.es/ "))
        assertEquals("https://casa.midominio.es", tidy("https://casa.midominio.es:443"))
        assertEquals("https://casa.midominio.es:8443", tidy("HTTPS://casa.midominio.es:8443"))
        for (bad in listOf(
            "http://casa.midominio.es", "casa", "192.168.1.10", "https://192.168.1.10:8443", "casa.midominio.es/x",
            "user@casa.midominio.es", "casa.midominio.es?x", "casa.midominio.es:0", "casa.midominio.es:99999",
            "casa midominio.es", "",
        )) {
            assertNull(bad, tidy(bad))
        }
    }
}
