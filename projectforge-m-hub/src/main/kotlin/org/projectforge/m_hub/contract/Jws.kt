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

import java.time.Duration
import java.time.Instant
import java.util.Base64

/**
 * A token in compact serialization (RFC 7515), parsed but not verified.
 */
class Jws private constructor(
    val alg: String,
    val typ: String?,
    val kid: String?,
    val signingInput: ByteArray,
    val signature: ByteArray,
    val claims: ClaimSet,
) {
    /** Whether the header `typ` is [expected], case-insensitively, with or without the prefix `application/`. */
    fun isType(expected: String): Boolean =
        typ != null && (typ.equals(expected, ignoreCase = true) || typ.equals("application/$expected", ignoreCase = true))

    companion object {
        /** A longer token isn't parsed (section 3.1). */
        const val MAX_TOKEN_LENGTH = 4096

        private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_."

        /**
         * Parses [token] without checking its signature. Header and claims are JSON objects without a member twice; a
         * header with `crit` is refused, and `jku`, `x5u`, `x5c` and `jwk` are never used.
         */
        fun parse(token: String, limit: Int = MAX_TOKEN_LENGTH): Jws {
            if (token.length > limit) refuse(Refusal.MALFORMED, "longer than $limit bytes")
            // Only the letters of base64url and the dots: a decoder skipping a line break would give one token two texts.
            if (token.any { it !in ALPHABET }) refuse(Refusal.MALFORMED, "a character outside base64url")
            val parts = token.split('.')
            if (parts.size != 3) refuse(Refusal.MALFORMED, "not three parts")
            val header = ClaimSet(decodeObject(parts[0], "header"))
            val claims = ClaimSet(decodeObject(parts[1], "claims"))
            val signature = decodeBase64Url(parts[2]) ?: refuse(Refusal.MALFORMED, "signature not base64url")
            if (header.has("crit")) refuse(Refusal.MALFORMED, "header crit")
            val alg = try {
                header.str("alg")
            } catch (ex: ClaimException) {
                null
            } ?: refuse(Refusal.ALGORITHM, "no alg")
            val typ = try {
                header.str("typ")
            } catch (ex: ClaimException) {
                refuse(Refusal.TYPE, "typ not a string")
            }
            val kid = try {
                header.str("kid")
            } catch (ex: ClaimException) {
                refuse(Refusal.KEY, "kid not a string")
            }
            return Jws(alg, typ, kid, "${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII), signature, claims)
        }

        private fun decodeObject(part: String, what: String): Map<String, JsonValue> {
            val bytes = decodeBase64Url(part) ?: refuse(Refusal.MALFORMED, "$what not base64url")
            return try {
                StrictJson.parseObject(bytes, StrictJson.TOKEN_MAX_DEPTH).members
            } catch (ex: JsonFormatException) {
                refuse(Refusal.MALFORMED, "$what: ${ex.message}")
            }
        }

        /** Strict base64url without padding: trailing bits must be zero, as Go's RawURLEncoding.Strict(). */
        fun decodeBase64Url(s: String): ByteArray? {
            if (s.length % 4 == 1) return null
            val bytes = try {
                Base64.getUrlDecoder().decode(s)
            } catch (ex: IllegalArgumentException) {
                return null
            }
            // Non-canonical encodings (bits set beyond the data) would let two texts give one token.
            if (Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) != s) return null
            return bytes
        }
    }
}

/** A claim of the wrong type or against the rules; the caller decides the class of the refusal. */
class ClaimException(message: String) : Exception(message)

/**
 * The members of a JSON object of a token. A member `null` counts as absent.
 */
class ClaimSet(val members: Map<String, JsonValue>) {
    val size: Int get() = members.size

    /** Whether the member is present, `null` included. */
    fun has(name: String): Boolean = members.containsKey(name)

    fun raw(name: String): JsonValue? = members[name]?.takeIf { it != JsonValue.Null }

    /** The string [name], null if absent. */
    fun str(name: String): String? {
        val value = raw(name) ?: return null
        val s = (value as? JsonValue.Str)?.value ?: throw ClaimException("$name: not a string")
        if (Rules.hasBrokenText(s)) throw ClaimException("$name: an invalid character")
        return s
    }

    /** The text [name] by the rules of section 3.1, "" if absent. */
    fun text(name: String): String {
        val s = str(name) ?: return ""
        if (!Rules.validText(s)) {
            throw ClaimException("$name: longer than 320 bytes, or with a control character, a change of the direction or U+FFFD")
        }
        return s
    }

    /** The id [name] (a string or an integer) as text by the rules of section 3.1, null if absent. */
    fun id(name: String): String? {
        val value = raw(name) ?: return null
        return try {
            parseId(value)
        } catch (ex: ClaimException) {
            throw ClaimException("$name: ${ex.message}")
        }
    }

    fun obj(name: String): ClaimSet? {
        val value = raw(name) ?: return null
        return ClaimSet((value as? JsonValue.Obj)?.members ?: throw ClaimException("$name: not an object"))
    }

    fun array(name: String): List<JsonValue>? {
        val value = raw(name) ?: return null
        return (value as? JsonValue.Arr)?.elements ?: throw ClaimException("$name: not an array")
    }

    fun boolean(name: String): Boolean {
        val value = raw(name) ?: return false
        return (value as? JsonValue.Bool)?.value ?: throw ClaimException("$name: not a boolean")
    }

    /** The date [name] in seconds, a non-negative JSON integer; null if absent. */
    fun numericDate(name: String): Long? {
        val value = raw(name) ?: return null
        val num = value as? JsonValue.Num
        if (num == null || !num.integral || !INTEGER.matches(num.text)) throw ClaimException("$name: not an integer")
        val n = num.text.toLongOrNull()
        if (n == null || n < 0) throw ClaimException("$name: out of range")
        return n
    }

    // The checks of section 3.1.

    fun checkIssuer(issuer: String) {
        val iss = try {
            str("iss")
        } catch (ex: ClaimException) {
            null
        }
        if (iss != issuer) refuse(Refusal.ISSUER, "iss \"${Rules.short(iss ?: "")}\"")
    }

    fun checkAudience(audience: String) {
        when (val aud = raw("aud")) {
            is JsonValue.Str -> if (aud.value == audience) return else refuse(
                Refusal.AUDIENCE,
                "aud \"${Rules.short(aud.value)}\""
            )

            is JsonValue.Arr -> if (aud.elements.all { it is JsonValue.Str } &&
                aud.elements.any { (it as JsonValue.Str).value == audience }
            ) return

            else -> {}
        }
        refuse(Refusal.AUDIENCE, "aud without $audience")
    }

    /**
     * Refuses a token without `iat`, issued in the future, expired, valid longer than its profile allows or older than
     * its maximal age, at the clock [now], with [LEEWAY].
     */
    fun checkTime(now: Instant, lifetime: Lifetime) {
        val iat = try {
            numericDate("iat")
        } catch (ex: ClaimException) {
            null
        } ?: refuse(Refusal.TIME, "no iat")
        val issued = Instant.ofEpochSecond(iat)
        if (issued.isAfter(now.plus(LEEWAY))) refuse(Refusal.TIME, "iat in the future")
        val exp = try {
            numericDate("exp")
        } catch (ex: ClaimException) {
            refuse(Refusal.TIME, ex.message ?: "exp")
        }
        if ((lifetime.longest != null || lifetime.requireExp) && exp == null) refuse(Refusal.TIME, "no exp")
        if (exp != null) {
            val expires = Instant.ofEpochSecond(exp)
            when {
                !now.isBefore(expires.plus(LEEWAY)) -> refuse(Refusal.TIME, "expired")
                expires.isBefore(issued) -> refuse(Refusal.TIME, "exp before iat")
                lifetime.longest != null && Duration.between(issued, expires) > lifetime.longest ->
                    refuse(Refusal.TIME, "valid longer than ${lifetime.longest}")
            }
        }
        if (lifetime.maxAge != null && Duration.between(issued, now) > lifetime.maxAge.plus(LEEWAY)) {
            refuse(Refusal.TIME, "issued more than ${lifetime.maxAge} ago")
        }
    }

    /** The `contract_version`, [ContractVersion.CURRENT] if absent and not [required]. */
    fun checkContractVersion(required: Boolean): String {
        val version = try {
            str("contract_version")
        } catch (ex: ClaimException) {
            refuse(Refusal.CONTRACT_VERSION, "not a string")
        }
        if (version == null) {
            if (required) refuse(Refusal.CONTRACT_VERSION, "missing")
            return ContractVersion.CURRENT
        }
        val major = ContractVersion.major(version)
            ?: refuse(Refusal.CONTRACT_VERSION, "\"${Rules.short(version)}\" malformed")
        if (major !in ContractVersion.ACCEPTED_MAJORS) refuse(Refusal.CONTRACT_VERSION, "major version $major not accepted")
        return version
    }

    /** The `jti`: at most 320 bytes, no control characters; required or not. */
    fun tokenId(required: Boolean): String {
        val jti = try {
            str("jti")
        } catch (ex: ClaimException) {
            refuse(Refusal.CLAIMS, ex.message ?: "jti")
        }
        if (required && jti.isNullOrEmpty()) refuse(Refusal.CLAIMS, "no jti")
        if (jti != null && !Rules.validText(jti)) refuse(Refusal.CLAIMS, "jti against the rules of a text")
        return jti ?: ""
    }

    companion object {
        /** The clock difference between the two sides accepted (section 3.1). */
        val LEEWAY: Duration = Duration.ofSeconds(30)

        /** A JSON integer: digits with an optional minus, no fraction, no exponent; not -0. */
        private val INTEGER = Regex("^(0|-?[1-9][0-9]*)$")

        /** An id of a string or an integer; the integer 7 and the string "7" are the same id. */
        fun parseId(value: JsonValue): String {
            val id = when {
                value is JsonValue.Str -> value.value
                value is JsonValue.Num && value.integral && INTEGER.matches(value.text) -> value.text
                else -> throw ClaimException("a string or an integer expected")
            }
            if (!Rules.validId(id)) {
                throw ClaimException("blank, longer than 128 bytes, or with white space, a control or format character or U+FFFD")
            }
            return id
        }
    }
}

/**
 * The rules of time of a profile: [longest] the longest `exp - iat` (null: `exp` not required), [maxAge] the oldest
 * `iat` (null: no limit), [requireExp] `exp` required of whatever lifetime.
 */
data class Lifetime(val longest: Duration? = null, val maxAge: Duration? = null, val requireExp: Boolean = false)
