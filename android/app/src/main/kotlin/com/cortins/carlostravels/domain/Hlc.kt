package com.cortins.carlostravels.domain

/**
 * Hybrid logical clock: UTC milliseconds (15 digits), counter (4 digits) and device id.
 * The encoded form is compared as text.
 */
data class Hlc(val millis: Long, val counter: Int, val deviceId: String) : Comparable<Hlc> {

    fun encode(): String =
        millis.toString().padStart(MILLIS_DIGITS, '0') + "-" +
            counter.toString().padStart(COUNTER_DIGITS, '0') + "-" + deviceId

    override fun compareTo(other: Hlc): Int = encode().compareTo(other.encode())

    companion object {
        private const val MILLIS_DIGITS = 15
        private const val COUNTER_DIGITS = 4
        const val MAX_COUNTER = 9999
        // ASCII digits only: on Android \d also matches the digits of other scripts.
        private val FORMAT = Regex("""([0-9]{15})-([0-9]{4})-([A-Za-z0-9-]{1,64})""")

        /** How far ahead of the local clock a stamp from another phone may be. */
        const val MAX_AHEAD_MILLIS = 24L * 60 * 60 * 1000

        fun isValid(text: String): Boolean = FORMAT.matches(text)

        /** True for a well formed stamp too far in the future to be accepted yet. */
        fun isTooFarAhead(text: String, now: Long): Boolean =
            parse(text)?.let { it.millis > now + MAX_AHEAD_MILLIS } == true

        fun parse(text: String): Hlc? {
            val match = FORMAT.matchEntire(text) ?: return null
            val (millis, counter, device) = match.destructured
            return Hlc(millis.toLong(), counter.toInt(), device)
        }
    }
}

/** Issues strictly increasing timestamps, even if the wall clock goes backwards. */
class HlcClock(
    private val deviceId: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var millis = 0L
    private var counter = 0

    /** Records a timestamp seen from storage or from another device. */
    @Synchronized
    fun observe(hlc: String) {
        val seen = Hlc.parse(hlc) ?: return
        if (seen.millis > millis || (seen.millis == millis && seen.counter > counter)) {
            millis = seen.millis
            counter = seen.counter
        }
    }

    @Synchronized
    fun tick(): String {
        val wall = now()
        if (wall > millis) {
            millis = wall
            counter = 0
        } else if (counter < Hlc.MAX_COUNTER) {
            counter++
        } else {
            millis++
            counter = 0
        }
        return Hlc(millis, counter, deviceId).encode()
    }
}
