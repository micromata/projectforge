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


package org.projectforge.externalapps

import org.projectforge.common.json.PfJsonMapper
import tools.jackson.databind.JsonNode
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The client token of an app at the directory ProjectForge serves it ([AppDirectoryServer]): HS256 with a key of its
 * own, [key] of the shared secret of the run, so that it is never a token of [AppToken] and the other way round. The
 * app (its id, the `product`) is its issuer and subject. Pinned by the golden file `client-token.json` (the contract of
 * the first app).
 */
object AppClientToken {
    /** The header `typ` of the tokens of [product]. */
    fun typ(product: String) = "$product-client+jwt"

    /** The longest the token is valid (`exp - iat`). */
    const val MAX_LIFETIME_SECONDS = 60L

    /** How far the clock of the app may be ahead (the same host: little). */
    const val LEEWAY_SECONDS = 5L

    /** The major version of the contract accepted (claim `contract_version`). */
    const val CONTRACT_MAJOR = "1"

    /** A longer token is refused unread. */
    const val MAX_LENGTH = 2048

    private val decoder = Base64.getUrlDecoder()

    private val encoder = Base64.getUrlEncoder().withoutPadding()

    private val BASE64URL = Regex("""[A-Za-z0-9_-]+""")

    /** `HMAC-SHA256(key = the UTF-8 bytes of the secret, message = "<product>-client")`, the 32 bytes of the MAC. */
    fun key(product: String, secret: String): ByteArray = hmac(secret.toByteArray(), "$product-client".toByteArray())

    /**
     * Whether [token] is a client token of the app [product] signed with [key] valid at [now]: the signature first (a
     * token not signed with the key is never parsed), then the header (`alg` HS256, `typ` [typ], nothing else that
     * matters) and the claims (`iss`, `sub` [product], `aud` [AppToken.ISSUER], `iat` and `exp` at most
     * [MAX_LIFETIME_SECONDS] apart, [now] in between with [LEEWAY_SECONDS] for `iat`, a `jti`, `contract_version` of
     * [CONTRACT_MAJOR], no `tenant`).
     */
    fun verify(product: String, token: String, key: ByteArray, now: Instant): Boolean {
        if (token.length > MAX_LENGTH) return false
        val parts = token.split('.')
        if (parts.size != 3 || parts.any { !BASE64URL.matches(it) }) return false
        val expected = hmac(key, "${parts[0]}.${parts[1]}".toByteArray())
        // Compared as the canonical text as well: the decoder ignores the trailing bits, one signature has one form.
        val signature = decode(parts[2])?.takeIf { encoder.encodeToString(it) == parts[2] } ?: return false
        if (!MessageDigest.isEqual(expected, signature)) return false
        val header = json(parts[0]) ?: return false
        val claims = json(parts[1]) ?: return false
        if (header.text("alg") != "HS256" || header.text("typ") != typ(product) || header.has("crit")) return false
        if (claims.text("iss") != product || claims.text("sub") != product || claims.text("aud") != AppToken.ISSUER) return false
        if (claims.has("tenant") || claims.text("jti").isNullOrEmpty()) return false
        if (claims.text("contract_version")?.substringBefore('.') != CONTRACT_MAJOR) return false
        val iat = claims.seconds("iat") ?: return false
        val exp = claims.seconds("exp") ?: return false
        val at = now.epochSecond
        return exp > iat && exp - iat <= MAX_LIFETIME_SECONDS && iat <= at + LEEWAY_SECONDS && at < exp
    }

    private fun hmac(key: ByteArray, message: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(message)

    private fun decode(part: String): ByteArray? = runCatching { decoder.decode(part) }.getOrNull()

    private fun json(part: String): JsonNode? =
        decode(part)?.let { runCatching { PfJsonMapper.plain.readTree(String(it, Charsets.UTF_8)) }.getOrNull() }?.takeIf { it.isObject }

    private fun JsonNode.text(field: String): String? = get(field)?.takeIf { it.isString }?.stringValue()

    private fun JsonNode.seconds(field: String): Long? = get(field)?.takeIf { it.isIntegralNumber && it.canConvertToLong() }?.longValue()
}
