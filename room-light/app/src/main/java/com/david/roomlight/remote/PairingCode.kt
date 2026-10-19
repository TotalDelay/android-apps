package com.david.roomlight.remote

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The pairing code the PC sends with every request (`Authorization: Bearer <code>`).
 * Eight characters, capital letters and digits, without look-alikes (0/O, 1/I/L).
 */
object PairingCode {
    const val LENGTH = 8
    const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

    private val random = SecureRandom()

    fun generate(): String = buildString(LENGTH) {
        repeat(LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
    }

    /** The code from an Authorization header value, or null if it is not a Bearer header. */
    fun fromHeader(header: String?): String? {
        val h = header?.trim() ?: return null
        val space = h.indexOf(' ')
        if (space < 0 || !h.substring(0, space).equals("Bearer", ignoreCase = true)) return null
        return h.substring(space + 1).trim().takeIf { it.isNotEmpty() }
    }

    /**
     * True when [header] carries [expected]. Letter case does not matter (the code is
     * read off a screen and typed), nor do spaces or dashes inside it (the app shows it
     * as two groups of four). Compared in constant time.
     */
    fun matches(header: String?, expected: String?): Boolean {
        val given = fromHeader(header)?.filterNot { it.isWhitespace() || it == '-' } ?: return false
        if (expected.isNullOrEmpty()) return false
        return MessageDigest.isEqual(
            given.uppercase().toByteArray(Charsets.UTF_8),
            expected.uppercase().toByteArray(Charsets.UTF_8),
        )
    }
}
