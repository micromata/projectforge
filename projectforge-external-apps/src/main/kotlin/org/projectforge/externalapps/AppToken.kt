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

import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The signed token of every call of an app (dev-docs/external-apps.md): a JWT, HS256 with the shared secret, issued
 * by ProjectForge (`iss`) for the app (`aud`, its id), valid for [TTL_SECONDS]. Its type (claim `typ`): [signSystem]
 * for the calls of ProjectForge itself; [signUser] for a call for a user, with the roles of the app the user has (claim
 * `roles`, sorted, left out if none) and the ids of the user's groups (claim `groups`). Pinned by the golden file
 * `service-token.json` (the contract of the first app).
 */
object AppToken {
    const val ISSUER = "projectforge"

    const val TTL_SECONDS = 60L

    /** The subject of the calls of ProjectForge itself. */
    const val SYSTEM = "system"

    /** The claim `typ` of a token. */
    enum class Type(val claim: String) { SYSTEM("system"), USER("user") }

    /** An app refuses a shorter secret. */
    const val MIN_SECRET_LENGTH = 32

    /** The most groups a user token carries. */
    const val MAX_GROUPS = 1000

    /**
     * The groups of a user as the token carries them: positive, distinct, sorted, at most [MAX_GROUPS] (an app
     * refuses more; fewer groups give fewer rights, never more).
     */
    fun groupIds(groups: Collection<Long>): List<Long> = groups.filter { it > 0 }.distinct().sorted().take(MAX_GROUPS)

    /** The ids of ProjectForge and [SYSTEM]: nothing to escape in the JSON. */
    private val SUBJECT = Regex("""[A-Za-z0-9._:@-]{1,200}""")

    /** The id of an app (ExternalAppDescriptor): nothing to escape. */
    private val AUDIENCE = Regex("[a-z][a-z0-9]{1,30}")

    private val ROLE = Regex("[A-Z][A-Z0-9_]{0,63}")

    private val HEADER = base64("""{"alg":"HS256","typ":"JWT"}""".toByteArray())

    private val random = SecureRandom()

    /** A new shared secret: 32 random bytes, base64url (43 characters). */
    fun generateSecret(): String = base64(ByteArray(32).also { random.nextBytes(it) })

    /**
     * A token of a call of ProjectForge itself: the subject [SYSTEM], no roles.
     * @param audience The id of the app.
     * @param secret Its UTF-8 bytes are the key, at least [MIN_SECRET_LENGTH] of them.
     * @param id The jti, random by default.
     */
    fun signSystem(audience: String, secret: String, issuedAt: Instant = Instant.now(), id: String = randomId()): String =
        sign(audience, secret, SYSTEM, Type.SYSTEM, issuedAt, id, emptyList())

    /**
     * A token of a call for the user [userId] (never [SYSTEM]).
     * @param audience The id of the app.
     * @param secret Its UTF-8 bytes are the key, at least [MIN_SECRET_LENGTH] of them.
     * @param id The jti, random by default.
     * @param roles The roles of the user in the app (names of its descriptor).
     */
    fun signUser(
        audience: String,
        secret: String,
        userId: String,
        issuedAt: Instant = Instant.now(),
        id: String = randomId(),
        roles: Collection<String> = emptyList(),
        groups: Collection<Long> = emptyList(),
    ): String {
        require(userId != SYSTEM) { "A user token for the system." }
        return sign(audience, secret, userId, Type.USER, issuedAt, id, roles, groups)
    }

    private fun sign(
        audience: String,
        secret: String,
        subject: String,
        type: Type,
        issuedAt: Instant,
        id: String,
        roles: Collection<String>,
        groups: Collection<Long> = emptyList(),
    ): String {
        val key = secret.toByteArray()
        require(key.size >= MIN_SECRET_LENGTH) { "The token secret is too short (${key.size} bytes, at least $MIN_SECRET_LENGTH needed)." }
        require(SUBJECT.matches(subject)) { "Invalid subject of a token." }
        require(SUBJECT.matches(id)) { "Invalid id of a token." }
        require(AUDIENCE.matches(audience)) { "Invalid audience of a token." }
        require(roles.all { ROLE.matches(it) }) { "Invalid role of a token." }
        val iat = issuedAt.epochSecond
        // Names of roles (ROLE): nothing to escape.
        val rolesClaim = if (roles.isEmpty()) "" else roles.distinct().sorted().joinToString(",", ""","roles":[""", "]") { "\"$it\"" }
        // The groups of ProjectForge of the user: numbers, positive, at most MAX_GROUPS.
        val groupIds = groupIds(groups)
        val groupsClaim = if (groupIds.isEmpty()) "" else groupIds.joinToString(",", ""","groups":[""", "]")
        val claims = """{"iss":"$ISSUER","aud":"$audience","sub":"$subject","typ":"${type.claim}","iat":$iat,"exp":${iat + TTL_SECONDS},"jti":"$id"$rolesClaim$groupsClaim}"""
        val signing = "$HEADER.${base64(claims.toByteArray())}"
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        return "$signing.${base64(mac.doFinal(signing.toByteArray()))}"
    }

    private fun randomId(): String = base64(ByteArray(16).also { random.nextBytes(it) })

    private fun base64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

/**
 * Where an app is called, and with which secret: from its supervision, while it is healthy and ready
 * ([ExternalAppHost.endpoint]). The secret is never shown ([toString]). Public for the tests of code calling an app
 * (a stub of it); otherwise made by the supervision only.
 * @param audience The id of the app.
 */
class ExternalAppEndpoint(val baseUrl: String, private val secret: String, private val audience: String) {
    /**
     * The value of the Authorization header of a call of ProjectForge itself (e.g. a job): a system token. Never for
     * a call on behalf of a user (the proxy): that is [authorization].
     */
    fun systemAuthorization(): String = "Bearer ${AppToken.signSystem(audience, secret)}"

    /**
     * The value of the Authorization header of a call for the user [userId] with its [roles] in the app and the ids of
     * its groups of ProjectForge [groups] (the proxy): the app knows the groups of a user from its token only.
     */
    fun authorization(userId: Long, roles: Collection<String>, groups: Collection<Long> = emptyList()): String =
        "Bearer ${AppToken.signUser(audience, secret, userId.toString(), roles = roles, groups = groups)}"

    override fun toString(): String = "ExternalAppEndpoint(baseUrl=${withoutCredentials(baseUrl)})"
}
