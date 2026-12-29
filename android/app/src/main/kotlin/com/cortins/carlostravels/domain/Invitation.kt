package com.cortins.carlostravels.domain

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** A group of phones that will share their trips. */
data class Family(val id: String, val name: String)

/**
 * The invitation to a family, as a link. It only says which family to join: it is not a key.
 * Everything that arrives in one is untrusted. The rules are in docs/vectores/README.md.
 */
object Invitation {
    private const val HTTPS_PREFIX = "https://cortins-05.github.io/carlostravels/unirse/#"
    private const val APP_PREFIX = "carlostravels://unirse?"
    private const val MAX_LINK_LENGTH = 2048
    const val MAX_NAME_POINTS = 40

    enum class Error { NOT_INVITATION, ENCODING, DUPLICATE, VERSION, FAMILY_ID, NAME }

    sealed interface Result {
        data class Ok(val family: Family) : Result
        data class Rejected(val error: Error) : Result
    }

    private val uuid = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

    fun parse(link: String): Result {
        val text = link.trim { it == ' ' || it == '\t' || it == '\n' || it == '\r' }
        if (text.length > MAX_LINK_LENGTH || text.any { it !in '!'..'~' }) return reject(Error.NOT_INVITATION)
        val prefix = listOf(HTTPS_PREFIX, APP_PREFIX).firstOrNull { text.startsWith(it) }
            ?: return reject(Error.NOT_INVITATION)
        val data = text.substring(prefix.length)
        if ('#' in data) return reject(Error.NOT_INVITATION)

        val pairs = data.split('&').filter { it.isNotEmpty() }.map {
            val key = decode(it.substringBefore('=')) ?: return reject(Error.ENCODING)
            val value = decode(it.substringAfter('=', "")) ?: return reject(Error.ENCODING)
            key to value
        }
        val values = pairs.toMap()
        if (values.size != pairs.size) return reject(Error.DUPLICATE)
        if (values["v"] != "1") return reject(Error.VERSION)
        val id = values["f"]?.takeIf { uuid.matches(it) } ?: return reject(Error.FAMILY_ID)
        val name = values["n"]?.takeIf(::isValidName) ?: return reject(Error.NAME)
        return Result.Ok(Family(id.lowercase(), name))
    }

    /** The link for the QR code and for sharing. */
    fun https(family: Family): String = HTTPS_PREFIX + query(family)

    /** The link that opens the app. */
    fun app(family: Family): String = APP_PREFIX + query(family)

    fun isValidName(name: String): Boolean {
        val points = name.codePoints().toArray()
        return points.size in 1..MAX_NAME_POINTS &&
            points.any { Character.getType(it) != Character.SPACE_SEPARATOR.toInt() } &&
            points.none { isForbidden(it) }
    }

    /** Control characters and whatever could reorder or break the text on screen. */
    private fun isForbidden(point: Int) = Character.isISOControl(point) ||
        point == 0x061C || point == 0x200E || point == 0x200F ||
        point in 0x2028..0x202E || point in 0x2066..0x2069 ||
        // Half of a surrogate pair is not a character.
        point in 0xD800..0xDFFF

    private fun reject(error: Error) = Result.Rejected(error)

    private fun query(family: Family) = "v=1&f=${family.id}&n=${encode(family.name)}"

    private fun encode(text: String) = buildString {
        for (byte in text.toByteArray(Charsets.UTF_8)) {
            val code = byte.toInt() and 0xFF
            val char = code.toChar()
            if (char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9' || char in "-._~") {
                append(char)
            } else {
                append('%').append(HEX[code shr 4]).append(HEX[code and 15])
            }
        }
    }

    /** Percent decoding only ('+' stays a plus) into strict UTF-8; null when malformed. */
    private fun decode(text: String): String? {
        val bytes = ByteArrayOutputStream()
        var index = 0
        while (index < text.length) {
            if (text[index] == '%') {
                if (index + 2 >= text.length) return null
                val high = text[index + 1].digitToIntOrNull(16) ?: return null
                val low = text[index + 2].digitToIntOrNull(16) ?: return null
                bytes.write(high * 16 + low)
                index += 3
            } else {
                bytes.write(text[index].code)
                index++
            }
        }
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private const val HEX = "0123456789ABCDEF"
}
