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


package org.projectforge.business.user.apikey

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.user.TokenLoginPolicy
import org.projectforge.business.user.UserGroupCache
import org.projectforge.framework.access.AccessChecker
import org.projectforge.framework.i18n.translate
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.web.IpRanges
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.security.SecureRandom
import java.time.LocalDate
import java.util.Base64
import java.util.Date

private val log = KotlinLogging.logger {}

/**
 * Creating, checking and revoking api keys ([ApiKeyDO]).
 *
 * A key is a bearer secret: whoever has it acts as its user within the key's scopes, without any further factor.
 * What limits the damage of a leaked key: the mandatory expiry (at most `projectforge.apiKeys.maxValidityDays`),
 * the scopes, the optional ip restriction, and the revocation by its user or an admin. Creating a key requires a
 * fresh second factor (checked by the rest endpoint), so a hijacked session isn't enough for a lasting access.
 */
@Service
class ApiKeyService {
    @Autowired
    private lateinit var accessChecker: AccessChecker

    @Autowired
    private lateinit var apiKeyDao: ApiKeyDao

    @Autowired(required = false)
    private var tokenLoginPolicy: TokenLoginPolicy? = null

    @Value("\${projectforge.apiKeys.maxValidityDays:365}")
    var maxValidityDays: Long = DEFAULT_MAX_VALIDITY_DAYS
        internal set

    /**
     * What a user enters for a new key.
     */
    class CreateData(
        var name: String? = null,
        var validUntil: LocalDate? = null,
        var scopes: Set<ApiKeyScope> = emptySet(),
        var allowedIps: String? = null,
    )

    /**
     * @param field The field of [CreateData] it concerns, null for the key as a whole.
     * @param i18nKey The message, to be translated with [params] (already translated where they are texts).
     */
    class ValidationError(val field: String?, val i18nKey: String, vararg val params: Any?)

    /**
     * The result of [authenticate]: the key and its effective scopes, or the reason of the refusal (for the log only,
     * the client is told nothing but 401).
     */
    sealed class AuthResult {
        class Success(val apiKey: ApiKeyDO, val user: PFUserDO, val access: ApiKeyAccess) : AuthResult()
        class Failure(val reason: String, val apiKey: ApiKeyDO? = null) : AuthResult()
    }

    /**
     * The scopes the user may give a key: those whose right the user has.
     */
    fun getGrantableScopes(user: PFUserDO): List<ApiKeyScope> {
        return ApiKeyScope.entries.filter { it.isGrantableTo(user, accessChecker) }
    }

    /**
     * The last day a new key of this user may be valid.
     */
    fun getMaxValidUntil(user: PFUserDO): LocalDate {
        return today(user).plusDays(maxValidityDays)
    }

    fun validate(user: PFUserDO, data: CreateData): List<ValidationError> {
        val errors = mutableListOf<ValidationError>()
        val name = data.name?.trim()
        if (name.isNullOrEmpty()) {
            errors.add(ValidationError("name", "validation.error.fieldRequired", translate("user.apiKey.name")))
        } else if (name.length > ApiKeyDO.MAX_NAME_LENGTH) {
            errors.add(ValidationError("name", "validation.error.maxLength", translate("user.apiKey.name"), ApiKeyDO.MAX_NAME_LENGTH))
        } else if (name.any { it.isISOControl() }) {
            // Line breaks etc. would end up in the log lines naming the key (forged log entries).
            errors.add(ValidationError("name", "user.apiKey.error.invalidName"))
        }
        if (apiKeyDao.listByUser(user.id).size >= MAX_KEYS_PER_USER) {
            errors.add(ValidationError(null, "user.apiKey.error.tooManyKeys", MAX_KEYS_PER_USER))
        }
        val validUntil = data.validUntil
        if (validUntil == null) {
            errors.add(ValidationError("validUntil", "validation.error.fieldRequired", translate("user.apiKey.validUntil")))
        } else if (validUntil.isBefore(today(user))) {
            errors.add(ValidationError("validUntil", "user.apiKey.error.validUntilInPast"))
        } else if (validUntil.isAfter(getMaxValidUntil(user))) {
            errors.add(ValidationError("validUntil", "user.apiKey.error.validUntilTooLate", maxValidityDays))
        }
        if (data.scopes.isEmpty()) {
            errors.add(ValidationError("scopes", "user.apiKey.error.noScope"))
        } else {
            val grantable = getGrantableScopes(user)
            data.scopes.filterNot { grantable.contains(it) }.forEach { scope ->
                // Not offered by the ui, so only a manipulated request ends up here.
                log.warn { "User #${user.id} '${user.username}' tried to create an api key with scope $scope not granted to the user." }
                errors.add(ValidationError("scopes", "user.apiKey.error.scopeNotGrantable", scope.name))
            }
        }
        val ips = data.allowedIps
        if (!ips.isNullOrBlank()) {
            val parsed = IpRanges.parse(ips)
            if (parsed.invalidEntries.isNotEmpty()) {
                errors.add(
                    ValidationError("allowedIps", "user.apiKey.error.invalidIps", parsed.invalidEntries.joinToString(", "))
                )
            } else if ((IpRanges.normalize(ips)?.length ?: 0) > ApiKeyDO.MAX_ALLOWED_IPS_LENGTH) {
                errors.add(ValidationError("allowedIps", "validation.error.maxLength", translate("user.apiKey.allowedIps"), ApiKeyDO.MAX_ALLOWED_IPS_LENGTH))
            }
        }
        return errors
    }

    /**
     * Creates a key for the given user, who is always the logged-in user (or, in tests, the user under test): the
     * owner is never taken from a request.
     *
     * @return The stored key and the key itself in clear text. The clear text is shown once and never stored.
     * @throws IllegalArgumentException if [validate] finds an error: the caller has to validate first.
     */
    fun create(user: PFUserDO, data: CreateData): Pair<ApiKeyDO, String> {
        val userId = requireNotNull(user.id) { "Can't create an api key for a user without id." }
        require(validate(user, data).isEmpty()) { "Invalid api key data, call validate first." }
        val key = generateKey()
        val entry = ApiKeyDO()
        entry.user = user
        entry.name = data.name!!.trim()
        entry.keyPrefix = key.take(KEY_PREFIX_DISPLAY_LENGTH)
        entry.keyHash = ApiKeyDao.hash(key)
        entry.scopes = ApiKeyScope.format(data.scopes)
        entry.validUntil = data.validUntil
        entry.allowedIps = IpRanges.normalize(data.allowedIps)
        entry.created = Date()
        apiKeyDao.insert(entry)
        log.info { "Api key #${entry.id} '${entry.name}' (${entry.keyPrefix}…) created for user #$userId '${user.username}', scopes: ${entry.scopes}, valid until ${entry.validUntil}, allowed ips: ${entry.allowedIps ?: "any"}." }
        return Pair(entry, key)
    }

    /**
     * Checks a key sent by a client. The user is taken fresh from the [UserGroupCache], so a user deactivated or
     * deleted since the key was created is refused at once, and the scopes are narrowed down to those the user may
     * still be granted.
     *
     * @param clientIp The client's address ([org.projectforge.web.WebUtils.getClientIp]).
     */
    fun authenticate(key: String?, clientIp: String?): AuthResult {
        if (key.isNullOrBlank() || !key.startsWith(KEY_PREFIX) || key.length != KEY_LENGTH) {
            return AuthResult.Failure("Not an api key of ProjectForge (format).")
        }
        val entry = apiKeyDao.findByKey(key) ?: return AuthResult.Failure("Unknown api key (revoked or never existed).")
        val user = UserGroupCache.getInstance().getUser(entry.user?.id)
            ?: return AuthResult.Failure("User #${entry.user?.id} of api key #${entry.id} not found.", entry)
        if (!user.hasSystemAccess()) {
            return AuthResult.Failure("User #${user.id} '${user.username}' of api key #${entry.id} is deactivated or deleted.", entry)
        }
        if (tokenLoginPolicy?.allows(user, TokenLoginPolicy.API_KEY) == false) {
            return AuthResult.Failure("User #${user.id} '${user.username}' of api key #${entry.id} may not log in by a token.", entry)
        }
        if (user.restrictedUser) {
            // May only log in and change the password, nothing an api key could be good for.
            return AuthResult.Failure("User #${user.id} '${user.username}' of api key #${entry.id} is a restricted user.", entry)
        }
        val validUntil = entry.validUntil
        if (validUntil == null || validUntil.isBefore(today(user))) {
            return AuthResult.Failure("Api key #${entry.id} of user '${user.username}' expired (valid until $validUntil).", entry)
        }
        val allowedIps = entry.allowedIps
        if (!allowedIps.isNullOrBlank() && !IpRanges.parse(allowedIps).ranges.contains(clientIp)) {
            return AuthResult.Failure("Api key #${entry.id} of user '${user.username}' used from $clientIp, not in its allowed ips: $allowedIps.", entry)
        }
        val scopes = ApiKeyScope.parse(entry.scopes).filter { it.isGrantableTo(user, accessChecker) }.toSet()
        apiKeyDao.updateLastUsedIfDue(entry, clientIp)
        return AuthResult.Success(entry, user, ApiKeyAccess(entry.id!!, scopes))
    }

    fun listByUser(userId: Long?): List<ApiKeyDO> = apiKeyDao.listByUser(userId)

    /**
     * All keys of all users, for the admin. The caller checks the access.
     */
    fun listAll(): List<ApiKeyDO> = apiKeyDao.listAll()

    /**
     * Revokes a key of the given user (the logged-in one): an id of another user's key revokes nothing.
     * @return True, if the key was revoked.
     */
    fun revokeOwn(user: PFUserDO, id: Long?): Boolean {
        val revoked = apiKeyDao.deleteOfUser(user.id, id) > 0
        if (revoked) {
            log.info { "Api key #$id revoked by its user #${user.id} '${user.username}'." }
        }
        return revoked
    }

    /**
     * Revokes a key of any user. The caller checks that the logged-in user is an admin.
     * @return True, if the key was revoked.
     */
    fun revoke(id: Long?, revokedBy: PFUserDO): Boolean {
        val entry = apiKeyDao.findById(id) ?: return false
        val revoked = apiKeyDao.delete(id) > 0
        if (revoked) {
            log.info { "Api key #$id '${entry.name}' of user #${entry.user?.id} revoked by admin #${revokedBy.id} '${revokedBy.username}'." }
        }
        return revoked
    }

    /**
     * True, if the key isn't valid anymore (shown as expired in the lists).
     */
    fun isExpired(entry: ApiKeyDO, user: PFUserDO): Boolean {
        return entry.validUntil?.isBefore(today(user)) != false
    }

    private fun today(user: PFUserDO): LocalDate = LocalDate.now(user.timeZone.toZoneId())

    companion object {
        const val DEFAULT_MAX_VALIDITY_DAYS = 365L

        /**
         * More keys per user than any script landscape needs; a limit nevertheless, so the table can't be filled up.
         * Expired keys count until they are purged or revoked.
         */
        const val MAX_KEYS_PER_USER = 20

        /**
         * Every key starts with this, so a leaked key is recognizable (e. g. by secret scanners) and the filter can
         * tell an api key from anything else.
         */
        const val KEY_PREFIX = "pf_"

        /**
         * 32 random bytes, base64url without padding: 43 chars, 256 bits.
         */
        private const val RANDOM_BYTES = 32

        const val KEY_LENGTH = 3 + 43

        /**
         * Shown in lists: the prefix and 6 chars of the random part.
         */
        private const val KEY_PREFIX_DISPLAY_LENGTH = 9

        private val secureRandom = SecureRandom()

        fun generateKey(): String {
            val bytes = ByteArray(RANDOM_BYTES)
            secureRandom.nextBytes(bytes)
            return KEY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
    }
}
