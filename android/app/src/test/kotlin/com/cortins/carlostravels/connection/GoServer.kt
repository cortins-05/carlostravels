package com.cortins.carlostravels.connection

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assume

private fun freePort() = ServerSocket(0).use { it.localPort }

/** The real family server, built from server/ and given with -PcarlosServer=/path/to/binary. */
class GoServer(private val folder: File) : AutoCloseable {
    private val binary = System.getProperty("carlosServer").also {
        Assume.assumeTrue("Set -PcarlosServer to run against the real server", it != null)
    }!!
    val port = freePort()
    var data = File(folder, "server-data").apply { mkdirs() }
    private var process: Process? = null

    init {
        start()
    }

    private fun command(vararg arguments: String) = ProcessBuilder(listOf(binary) + arguments).apply {
        environment().clear()
        environment()["CARLOS_DATA_DIR"] = data.path
        environment()["CARLOS_ADDR"] = "127.0.0.1:$port"
        environment()["CARLOS_MIN_FREE_GB"] = "0"
        redirectErrorStream(true)
    }

    fun start() {
        process = command("serve").redirectOutput(File(folder, "server.log")).start()
        repeat(200) {
            try {
                Socket(InetAddress.getLoopbackAddress(), port).close()
                return
            } catch (_: IOException) {
                Thread.sleep(25)
            }
        }
        error("The server did not start: " + File(folder, "server.log").readText())
    }

    fun stop() {
        process?.destroy()
        process?.waitFor(10, TimeUnit.SECONDS)
        process = null
    }

    /** Runs one administration order and returns what it printed. */
    fun run(vararg arguments: String): String {
        val order = command(*arguments).start()
        val output = order.inputStream.bufferedReader().readText()
        check(order.waitFor() == 0) { output }
        return output
    }

    /** The code as a person sees it, with its hyphens. */
    private fun code(output: String) = Regex("(?:[A-Z2-7]{4}-){7}[A-Z2-7]{4}").find(output)!!.value

    fun bootstrapCode() = code(run("bootstrap"))

    override fun close() = stop()
}

/**
 * TLS in front of the plain server, with a certificate that only the test client trusts, plus
 * the faults of real networks: no connection, a cut in the middle, a hotel's login page.
 */
class TlsProxy(private val target: Int) : AutoCloseable {
    private val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val serverSide = HandshakeCertificates.Builder().heldCertificate(certificate).build()
    private val clientSide = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
    private val socket = serverSide.sslContext().serverSocketFactory
        .createServerSocket(0, 50, InetAddress.getByName("localhost")) as SSLServerSocket
    private val open = CopyOnWriteArrayList<Socket>()

    val url get() = "https://localhost:${socket.localPort}"

    /** Bytes sent by phones to the server. */
    val received = AtomicLong()

    @Volatile var down = false
    @Volatile var captive = false

    /** A pause for every piece that goes up: a slow roaming connection. */
    @Volatile var delayMillis = 0L

    /** Cuts the line once this many bytes in total have gone up; -1 means never. */
    @Volatile var cutAfter = -1L

    /** Called as bytes go up, to change something in the middle of a transfer. */
    @Volatile var onBytes: (Long) -> Unit = {}

    /** A client that trusts this certificate and nothing else different from the app's. */
    fun client(base: OkHttpClient): OkHttpClient =
        base.newBuilder().sslSocketFactory(clientSide.sslSocketFactory(), clientSide.trustManager).build()

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val phone = try {
                    socket.accept()
                } catch (_: IOException) {
                    break
                }
                open += phone
                thread(isDaemon = true) { serve(phone) }
            }
        }
    }

    private fun serve(phone: Socket) {
        try {
            if (down) return phone.close()
            if (captive) return portal(phone)
            val server = Socket(InetAddress.getByName("127.0.0.1"), target)
            open += server
            thread(isDaemon = true) { pipe(server.getInputStream(), phone.getOutputStream(), phone, server, false) }
            pipe(phone.getInputStream(), server.getOutputStream(), phone, server, true)
        } catch (_: IOException) {
            phone.close()
        }
    }

    private fun portal(phone: Socket) {
        phone.getInputStream().read(ByteArray(65536))
        val page = "<html><body>Bienvenido al hotel. Inicie sesion.</body></html>"
        phone.getOutputStream().write(
            ("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${page.length}\r\n" +
                "Connection: close\r\n\r\n$page").toByteArray(),
        )
        phone.close()
    }

    private fun pipe(from: InputStream, to: OutputStream, phone: Socket, server: Socket, up: Boolean) {
        val buffer = ByteArray(16 * 1024)
        try {
            while (true) {
                val count = from.read(buffer)
                if (count < 0) break
                if (down || (captive && up)) break
                if (up) {
                    val total = received.addAndGet(count.toLong())
                    onBytes(total)
                    if (delayMillis > 0) Thread.sleep(delayMillis)
                    if (cutAfter in 0 until total) {
                        down = true
                        break
                    }
                }
                to.write(buffer, 0, count)
                to.flush()
            }
        } catch (_: IOException) {
            // One side went away.
        } finally {
            phone.close()
            server.close()
        }
    }

    override fun close() {
        socket.close()
        open.forEach { runCatching { it.close() } }
    }
}
