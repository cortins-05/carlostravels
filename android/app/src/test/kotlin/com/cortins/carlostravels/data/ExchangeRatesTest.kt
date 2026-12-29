package com.cortins.carlostravels.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Against a fake: the real service cannot be reached from where the tests run. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExchangeRatesTest {
    private val server = MockWebServer()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var rates: ExchangeRates

    @Before
    fun start() {
        server.start()
        rates = ExchangeRates(context, baseUrl = server.url("/"))
    }

    @After
    fun stop() = server.close()

    private fun answer(body: String, code: Int = 200) = server.enqueue(MockResponse(code = code, body = body))

    private fun row(rate: String, date: String = "2026-12-28") =
        """[{"date":"$date","base":"CNY","quote":"EUR","rate":$rate}]"""

    private fun ask() = runBlocking { rates.rate("2026-12-29", "CNY", "EUR") }

    @Test
    fun `asks only for the pair and the day, and keeps the answer for later`() {
        answer(row("0.14013"))
        assertEquals(KnownRate("0.14013", "2026-12-28"), ask())
        assertEquals("/v2/rates?date=2026-12-29&base=CNY&quotes=EUR", server.takeRequest().target)
        // Without network: the last one, with its date.
        server.close()
        assertEquals(KnownRate("0.14013", "2026-12-28"), ask())
    }

    @Test
    fun `anything else than a positive rate of the pair is ignored`() {
        for (body in listOf(
            "not json", "{}", "[]", row("0"), row("-1"), row("\"abc\""), row("1e999999"),
            """[{"date":"2026-12-28","base":"USD","quote":"EUR","rate":1}]""",
            row("1", "yesterday"), "[" + " ".repeat(20_000) + "]",
        )) {
            answer(body)
            assertNull(body.take(60), ask())
        }
        answer(row("1"), code = 500)
        assertNull(ask())
    }

    @Test
    fun `nothing is asked for what is not two currencies`() {
        assertNull(runBlocking { rates.rate("2026-12-29", "", "EUR") })
        assertNull(runBlocking { rates.rate("2026-12-29", "EUR", "EUR") })
        assertEquals(0, server.requestCount)
    }
}
