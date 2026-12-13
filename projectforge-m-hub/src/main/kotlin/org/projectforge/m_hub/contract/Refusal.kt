/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2026 Micromata GmbH, Germany (www.micromata.com)
//
// ProjectForge is dual-licensed.
//
// This community edition is free software; you can redistribute it and/or
// modify it under the terms of the GNU General Public License as published
// by the Free Software Foundation; version 3 of the License.
//
// This community edition is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
// Public License for more details.
//
// You should have received a copy of the GNU General Public License along
// with this program; if not, see http://www.gnu.org/licenses/.
//
/////////////////////////////////////////////////////////////////////////////

package org.projectforge.m_hub.contract

/**
 * The class of a refused token (docs/platform-contract.md; the classes of golden/platform-token.json), in the order a
 * token is checked.
 */
enum class Refusal(val code: String) {
    MALFORMED("malformed"),
    ALGORITHM("algorithm"),
    TYPE("type"),
    KEY("key"),
    SIGNATURE("signature"),
    ISSUER("issuer"),
    AUDIENCE("audience"),
    TIME("time"),
    CONTRACT_VERSION("contract_version"),
    ROLES("roles"),
    CLAIMS("claims"),
    SCOPE("scope"),

    /** The binding of the tenant unknown, purged, or not in a state the profile is accepted in. */
    TENANT("tenant");

    /**
     * The `err` of RFC 8935 for a refused event (golden/platform-event.json): malformed, type, claims, time,
     * contract_version, roles, scope: invalid_request; key: invalid_key; signature, issuer, audience, algorithm:
     * authentication_failed; tenant: access_denied.
     */
    val eventError: String
        get() = when (this) {
            KEY -> "invalid_key"
            SIGNATURE, ISSUER, AUDIENCE, ALGORITHM -> "authentication_failed"
            TENANT -> "access_denied"
            else -> "invalid_request"
        }
}

/**
 * A refused token: its class and the reason, for the log only (never answered, section 10.1).
 */
class TokenRefusedException(val refusal: Refusal, val reason: String) :
    Exception("token refused: ${refusal.code}: $reason")

/**
 * The token couldn't be checked, without the fault of the caller (the key set not fetched, the database not ready):
 * answered 503, not 401 or 400.
 */
class TokenUncheckedException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal fun refuse(refusal: Refusal, reason: String): Nothing = throw TokenRefusedException(refusal, reason)

/**
 * The rules of ids and texts of section 3.1, the same for a token, a call of the provisioning and an answer of the
 * directory API.
 */
object Rules {
    const val MAX_ID_LENGTH = 128
    const val MAX_TEXT_LENGTH = 320

    /** At most this many groups in a token (section 3.2). */
    const val MAX_GROUPS = 200

    /** A value of a token for the reason of a refusal, at most 64 characters. */
    fun short(s: String): String = if (s.length > 64) s.substring(0, 64) + "…" else s

    /**
     * An id: 1 to 128 bytes of UTF-8, no white space, no control or format character (Unicode category Cf), no U+FFFD
     * and no lone surrogate (both the mark of a text decoded with loss).
     */
    fun validId(id: String): Boolean {
        if (id.isEmpty() || utf8Length(id) > MAX_ID_LENGTH || hasBrokenText(id)) return false
        return id.codePoints().noneMatch { cp ->
            isWhiteSpace(cp) || Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT.toInt()
        }
    }

    /**
     * A text: at most 320 bytes of UTF-8, no control character, no change of the direction (U+202A to U+202E, U+2066 to
     * U+2069), no U+FFFD. Other format characters stay (the joiners of emoji and scripts).
     */
    fun validText(text: String): Boolean {
        if (utf8Length(text) > MAX_TEXT_LENGTH || hasBrokenText(text)) return false
        return text.codePoints().noneMatch { cp -> Character.isISOControl(cp) || isBidi(cp) }
    }

    /** U+FFFD or a lone surrogate (`\ud800` in JSON): refused, so that two distinct texts never become one. */
    fun hasBrokenText(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '�') return true
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= s.length || !Character.isLowSurrogate(s[i + 1])) return true
                i += 2
                continue
            }
            if (Character.isLowSurrogate(c)) return true
            i++
        }
        return false
    }

    fun utf8Length(s: String): Int {
        var n = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            n += when {
                cp < 0x80 -> 1
                cp < 0x800 -> 2
                cp < 0x10000 -> 3
                else -> 4
            }
            i += Character.charCount(cp)
        }
        return n
    }

    /** White space as Go's unicode.IsSpace (the property White_Space). */
    private fun isWhiteSpace(cp: Int): Boolean =
        cp in 0x09..0x0D || cp == 0x20 || cp == 0x85 || cp == 0xA0 || cp == 0x1680 || cp in 0x2000..0x200A ||
                cp == 0x2028 || cp == 0x2029 || cp == 0x202F || cp == 0x205F || cp == 0x3000

    private fun isBidi(cp: Int): Boolean = cp in 0x202A..0x202E || cp in 0x2066..0x2069
}
