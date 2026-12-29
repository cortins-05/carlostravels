package com.cortins.carlostravels.data

import android.content.Context
import androidx.core.content.edit
import com.cortins.carlostravels.domain.EventCodec
import com.cortins.carlostravels.domain.Money
import java.math.BigDecimal
import java.math.MathContext
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** One unit of a currency in another, as published on [date]. */
data class KnownRate(val rate: String, val date: String)

/**
 * Daily exchange rates from frankfurter.dev. Only the two currencies and the date are sent. The
 * last answer for each pair is kept, for when there is no network.
 */
class ExchangeRates(
    context: Context,
    client: OkHttpClient = OkHttpClient(),
    private val baseUrl: HttpUrl = "https://api.frankfurter.dev/".toHttpUrl(),
) {
    private val client = client.newBuilder()
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()
    private val prefs = context.getSharedPreferences("rates", Context.MODE_PRIVATE)

    /** The rate of [day], or the last one known for the pair, or null. */
    suspend fun rate(day: String, from: String, to: String): KnownRate? {
        if (!Money.isCurrency(from) || !Money.isCurrency(to) || from == to) return null
        val fetched = fetch(day, from, to)
        if (fetched != null) {
            val saved = last(from, to)
            if (saved == null || fetched.date >= saved.date) {
                prefs.edit { putString("$from/$to", "${fetched.date} ${fetched.rate}") }
            }
            return fetched
        }
        return last(from, to)
    }

    private fun last(from: String, to: String): KnownRate? =
        prefs.getString("$from/$to", null)?.split(' ')?.takeIf { it.size == 2 }?.let { KnownRate(it[1], it[0]) }

    private suspend fun fetch(day: String, from: String, to: String): KnownRate? = withContext(Dispatchers.IO) {
        if (!DATE.matches(day)) return@withContext null
        val url = baseUrl.newBuilder().addPathSegments("v2/rates")
            .addQueryParameter("date", day)
            .addQueryParameter("base", from)
            .addQueryParameter("quotes", to)
            .build()
        try {
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val source = response.body.source()
                // An answer longer than this is not the one asked for.
                if (source.request(MAX_BYTES + 1)) return@use null
                parse(source.readUtf8(), from, to)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun parse(body: String, from: String, to: String): KnownRate? {
        val rows = EventCodec.json.parseToJsonElement(body) as? JsonArray ?: return null
        return rows.firstNotNullOfOrNull { row ->
            val fields = row.jsonObject
            fun text(key: String) = (fields[key] as? JsonPrimitive)?.content
            if (text("base") != from || text("quote") != to) return@firstNotNullOfOrNull null
            val date = text("date")?.takeIf(DATE::matches) ?: return@firstNotNullOfOrNull null
            val number = text("rate")?.takeIf { it.length <= 40 }?.toBigDecimalOrNull()
                ?.takeIf { it.signum() > 0 && it < LIMIT && it > BigDecimal.ONE.divide(LIMIT) }
                ?: return@firstNotNullOfOrNull null
            // As many figures as a stored rate may have.
            Money.parseRate(number.round(MathContext(10)).toPlainString())?.let { KnownRate(it, date) }
        }
    }

    private companion object {
        const val TIMEOUT_SECONDS = 6L
        const val MAX_BYTES = 10_000L
        val DATE = Regex("""\d{4}-\d{2}-\d{2}""")
        val LIMIT = BigDecimal("1000000000")
    }
}
