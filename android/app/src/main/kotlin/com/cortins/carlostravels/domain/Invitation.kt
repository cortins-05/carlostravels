package com.cortins.carlostravels.domain

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import kotlinx.serialization.Serializable

/** Only changes words and icons. */
@Serializable
enum class GroupKind { FAMILY, FRIENDS }

/**
 * A group of phones that share their trips. In everything shared its id and name are still
 * called familyId and familyName.
 */
@Serializable
data class Group(val id: String, val name: String, val kind: GroupKind = GroupKind.FAMILY)

/** The family's own server and a single use code to pair with it. */
data class ServerInvitation(val url: String, val code: String)

/**
 * The invitation to a family, as a link. Version 1 only says which family to join: it is not a
 * key. Version 2 adds the family's server and a code that works once and for a few minutes.
 * Everything that arrives in one is untrusted. The rules are in docs/vectores/README.md.
 */
object Invitation {
    private const val HTTPS_PREFIX = "https://cortins-05.github.io/carlostravels/unirse/#"
    private const val APP_PREFIX = "carlostravels://unirse?"
    private const val MAX_LINK_LENGTH = 2048
    const val MAX_NAME_POINTS = 40

    enum class Error { NOT_INVITATION, ENCODING, DUPLICATE, VERSION, FAMILY_ID, NAME, SERVER, CODE }

    sealed interface Result {
        /** [server] comes in version 2; [drive] says the family shares through Google Drive. */
        data class Ok(
            val family: Group,
            val server: ServerInvitation? = null,
            val drive: Boolean = false,
            /** With [drive], what an iPhone needs to sign in. Not a secret. */
            val iosClientId: String? = null,
        ) : Result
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
        val version = values["v"]
        if (version != "1" && version != "2") return reject(Error.VERSION)
        val id = values["f"]?.takeIf { uuid.matches(it) } ?: return reject(Error.FAMILY_ID)
        val name = values["n"]?.takeIf(::isValidName) ?: return reject(Error.NAME)
        val kind = if (values["k"] == "friends") GroupKind.FRIENDS else GroupKind.FAMILY
        val family = Group(id.lowercase(), name, kind)
        if (version == "1") {
            val drive = values["t"] == "drive"
            // A malformed one is ignored: the family can still be joined.
            return Result.Ok(family, drive = drive, iosClientId = values["i"]?.takeIf { drive && isIosClientId(it) })
        }
        val server = values["s"]?.takeIf { ServerAddress.isCanonical(it) } ?: return reject(Error.SERVER)
        val code = values["c"]?.takeIf { pairingCode.matches(it) } ?: return reject(Error.CODE)
        return Result.Ok(family, ServerInvitation(server, code))
    }

    /** The link for the QR code and for sharing. */
    fun https(
        family: Group,
        server: ServerInvitation? = null,
        drive: Boolean = false,
        iosClientId: String? = null,
    ): String = HTTPS_PREFIX + query(family, server, drive, iosClientId)

    /** The link that opens the app. */
    fun app(
        family: Group,
        server: ServerInvitation? = null,
        drive: Boolean = false,
        iosClientId: String? = null,
    ): String = APP_PREFIX + query(family, server, drive, iosClientId)

    private val iosClient = Regex("[0-9]{1,30}-[a-z0-9]{1,64}\\.apps\\.googleusercontent\\.com")

    fun isIosClientId(text: String): Boolean = text.length <= 128 && iosClient.matches(text)

    private val pairingCode = Regex("[A-Z2-7]{32}")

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

    private fun query(family: Group, server: ServerInvitation?, drive: Boolean, iosClientId: String?): String {
        val common = "f=${family.id}&n=${encode(family.name)}"
        val link = when {
            server != null -> "v=2&$common&s=${encode(server.url)}&c=${server.code}"
            drive -> "v=1&$common&t=drive" +
                iosClientId?.takeIf(::isIosClientId)?.let { "&i=$it" }.orEmpty()
            else -> "v=1&$common"
        }
        // Always last, and only for friends: without it, a group is a family.
        return if (family.kind == GroupKind.FRIENDS) "$link&k=friends" else link
    }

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
