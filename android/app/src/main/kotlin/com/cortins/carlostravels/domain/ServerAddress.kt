package com.cortins.carlostravels.domain

/**
 * The address of a family server: https, a domain name (never a bare IP, certificates are for
 * names) and an optional port. Canonical form: "https://casa.example.org[:8443]".
 */
object ServerAddress {
    private val label = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")

    /** What a person types, tidied up; null when it cannot be an address. */
    fun normalise(typed: String): String? {
        var text = typed.trim()
        if (text.length > 300) return null
        val scheme = text.substringBefore("://", "")
        if (scheme.isNotEmpty()) {
            if (!scheme.equals("https", ignoreCase = true)) return null
            text = text.substringAfter("://")
        }
        text = text.removeSuffix("/")
        // A path, a user, a query or a fragment do not belong in the address.
        if (text.any { it in "/@?#" || it.isWhitespace() }) return null
        val host = text.substringBefore(':').lowercase().removeSuffix(".")
        val labels = host.split('.')
        if (host.length > 253 || labels.size < 2 || labels.any { !label.matches(it) }) return null
        // A top level domain has letters: this leaves out IP addresses.
        if (labels.last().none { it in 'a'..'z' }) return null
        if (':' !in text) return "https://$host"
        val port = text.substringAfter(':')
        if (port.isEmpty() || port.length > 5 || port.any { it !in '0'..'9' }) return null
        val number = port.toInt()
        if (number !in 1..65535) return null
        return if (number == 443) "https://$host" else "https://$host:$number"
    }

    /** Whether an address that came from elsewhere is already exactly in canonical form. */
    fun isCanonical(address: String): Boolean = address.startsWith("https://") && normalise(address) == address

    /** The part a person should look at: "casa.example.org" or "casa.example.org:8443". */
    fun host(address: String): String = address.removePrefix("https://")
}
