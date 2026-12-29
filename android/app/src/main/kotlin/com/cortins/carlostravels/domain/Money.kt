package com.cortins.carlostravels.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/**
 * Money is always a whole number of minor units. The decimals come from this ISO 4217 table,
 * not from the platform, so that every phone agrees.
 */
object Money {
    private val zeroDecimals = setOf(
        "BIF", "CLP", "DJF", "GNF", "ISK", "JPY", "KMF", "KRW", "PYG", "RWF",
        "UGX", "UYI", "VND", "VUV", "XAF", "XOF", "XPF",
    )
    private val threeDecimals = setOf("BHD", "IQD", "JOD", "KWD", "LYD", "OMR", "TND")
    private val fourDecimals = setOf("CLF", "UYW")
    private val spain = Locale.forLanguageTag("es-ES")
    private const val MAX_MINOR = 1_000_000_000_000_000L
    private const val MAX_RATE_LENGTH = 32
    private val plainPattern = Regex("""[0-9]+(\.[0-9]*)?|\.[0-9]+""")

    fun decimals(currency: String): Int = when (currency) {
        in zeroDecimals -> 0
        in threeDecimals -> 3
        in fourDecimals -> 4
        else -> 2
    }

    // The list, not Currency.getInstance: some phones build a currency from any three letters,
    // and a typing mistake such as "EUE" would pass.
    private val known: Set<String> by lazy { Currency.getAvailableCurrencies().mapTo(HashSet()) { it.currencyCode } }

    fun isCurrency(code: String): Boolean = code in known

    /**
     * Parses what a person types: "12,50", "12.50" or "1.234,56". Returns null when the text
     * is not a non-negative amount that fits the currency.
     */
    fun parse(text: String, currency: String): Long? {
        val decimals = decimals(currency)
        val clean = text.filterNot { it.isWhitespace() || it == '\u00a0' }
        if (clean.isEmpty() || clean.any { !it.isDigit() && it != ',' && it != '.' }) return null
        val lastComma = clean.lastIndexOf(',')
        val lastDot = clean.lastIndexOf('.')
        val normalized = when {
            lastComma >= 0 && lastDot >= 0 -> {
                val decimal = if (lastComma > lastDot) ',' else '.'
                val grouping = if (decimal == ',') '.' else ','
                // One decimal mark, and thousands in threes: "1.2.3,4" is a typing mistake.
                val parts = clean.split(decimal)
                if (parts.size != 2 || grouping in parts[1]) return null
                if (!Regex("""[1-9]\d{0,2}(\$grouping\d{3})*""").matches(parts[0])) return null
                parts[0].replace(grouping.toString(), "") + "." + parts[1]
            }
            lastComma >= 0 -> clean.replace(',', '.')
            // "1.234" is one thousand two hundred and thirty four for a two-decimal currency.
            lastDot >= 0 && decimals != 3 && Regex("""[1-9]\d{0,2}(\.\d{3})+""").matches(clean) ->
                clean.replace(".", "")
            else -> clean
        }
        if (normalized.count { it == '.' } > 1) return null
        val value = normalized.toBigDecimalOrNull() ?: return null
        if (value.stripTrailingZeros().scale() > decimals) return null
        val minor = value.movePointRight(decimals)
        if (minor > BigDecimal.valueOf(MAX_MINOR)) return null
        return minor.toBigInteger().toLong()
    }

    fun parseRate(text: String): String? {
        // Trailing zeros first: "0,9200000000000" is simply 0.92.
        val value = plainDecimal(text.trim().replace(',', '.'))?.stripTrailingZeros() ?: return null
        // At most 12 decimals, 18 significant digits and 18 digits before the point.
        if (value.signum() <= 0 || value.scale() > 12 || value.precision() > 18) return null
        if (value.precision() - value.scale() > 18) return null
        return value.toPlainString()
    }

    /**
     * Digits with an optional point, of bounded length. No signs or exponents: "1e2000000000" is
     * a valid BigDecimal that would take all the memory to use.
     */
    private fun plainDecimal(text: String): BigDecimal? =
        if (text.length <= MAX_RATE_LENGTH && plainPattern.matches(text)) BigDecimal(text) else null

    /** [toBase], or null when the rate or the amount, which may come from another phone, is unusable. */
    fun toBaseOrNull(amountMinor: Long, currency: String, rateToBase: String, baseCurrency: String): Long? = try {
        toBase(amountMinor, currency, rateToBase, baseCurrency).takeIf { it in -MAX_MINOR..MAX_MINOR }
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: ArithmeticException) {
        null
    }

    /** Converts to minor units of the base currency, rounding half up. */
    fun toBase(amountMinor: Long, currency: String, rateToBase: String, baseCurrency: String): Long {
        val rate = if (currency == baseCurrency) {
            BigDecimal.ONE
        } else {
            requireNotNull(plainDecimal(rateToBase)?.takeIf { it.signum() > 0 }) { "Invalid rate" }
        }
        return BigDecimal.valueOf(amountMinor)
            .movePointLeft(decimals(currency))
            .multiply(rate)
            .movePointRight(decimals(baseCurrency))
            .setScale(0, RoundingMode.HALF_UP)
            .longValueExact()
    }

    /** Plain number for an input field: "12,50". */
    fun toInput(amountMinor: Long, currency: String): String =
        BigDecimal.valueOf(amountMinor).movePointLeft(decimals(currency))
            .toPlainString().replace('.', ',')

    fun format(amountMinor: Long, currency: String): String {
        // A code this phone does not know, as another phone could send: never under another
        // currency's symbol.
        if (!isCurrency(currency)) return "${formatNumber(amountMinor, currency)}\u00a0$currency"
        val format = NumberFormat.getCurrencyInstance(spain)
        format.currency = Currency.getInstance(currency)
        val digits = decimals(currency)
        format.minimumFractionDigits = digits
        format.maximumFractionDigits = digits
        return format.format(BigDecimal.valueOf(amountMinor).movePointLeft(digits))
    }

    /** Like [format] without the currency symbol, for the columns of the bill. */
    fun formatNumber(amountMinor: Long, currency: String): String {
        val digits = decimals(currency)
        val format = NumberFormat.getNumberInstance(spain)
        format.minimumFractionDigits = digits
        format.maximumFractionDigits = digits
        return format.format(BigDecimal.valueOf(amountMinor).movePointLeft(digits))
    }
}
