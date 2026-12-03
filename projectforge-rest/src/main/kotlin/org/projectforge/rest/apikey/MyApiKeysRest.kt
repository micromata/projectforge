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


package org.projectforge.rest.apikey

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.user.apikey.ApiKeyScope
import org.projectforge.business.user.apikey.ApiKeyService
import org.projectforge.framework.access.AccessChecker
import org.projectforge.framework.i18n.translate
import org.projectforge.framework.i18n.translateMsg
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.time.TimeUnit
import org.projectforge.rest.config.Rest
import org.projectforge.rest.core.AccessChecked
import org.projectforge.rest.pub.next.TwoFactorRequired
import org.projectforge.security.My2FAService
import org.projectforge.ui.ResponseAction
import org.projectforge.ui.ValidationError
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.time.format.DateTimeParseException

private val log = KotlinLogging.logger {}

/**
 * The api keys of the logged-in user (My account of projectforge-next). Everything works on the logged-in user's
 * own keys only: the owner of a new key is the logged-in user, a revocation deletes nothing of another user.
 */
@RestController
@RequestMapping("${Rest.URL}/myAccount/apiKeys")
class MyApiKeysRest {
    @Autowired
    private lateinit var accessChecker: AccessChecker

    @Autowired
    private lateinit var apiKeyService: ApiKeyService

    @Autowired
    private lateinit var my2FAService: My2FAService

    class Scope(val value: String, val label: String, val description: String)

    class InitData(
        val keys: List<ApiKeyDTO>,
        /** The scopes the user may give a key. */
        val scopes: List<Scope>,
        /** ISO date: the latest validUntil allowed. */
        val maxValidUntil: String,
        val maxValidityDays: Long,
        /** False for a restricted or demo user (a shared account). */
        val writeAccess: Boolean,
    )

    class CreateData(
        var name: String? = null,
        /** ISO date (yyyy-MM-dd). */
        var validUntil: String? = null,
        var scopes: List<String>? = null,
        var allowedIps: String? = null,
    )

    /**
     * @param key The new key in clear text: shown once, it can't be retrieved afterwards.
     */
    class CreateResult(val key: String, val apiKey: ApiKeyDTO, val keys: List<ApiKeyDTO>)

    @AccessChecked("Own user only (logged-in user's api keys)")
    @GetMapping
    fun list(): InitData {
        val user = ThreadLocalUserContext.requiredLoggedInUser
        return InitData(
            keys = getKeys(),
            scopes = apiKeyService.getGrantableScopes(user).map {
                Scope(it.name, translate(it.i18nKey), translate("${it.i18nKey}.description"))
            },
            maxValidUntil = apiKeyService.getMaxValidUntil(user).toString(),
            maxValidityDays = apiKeyService.maxValidityDays,
            writeAccess = !accessChecker.isRestrictedOrDemoUser,
        )
    }

    /**
     * Creates a key of the logged-in user. Requires a fresh second factor (not older than
     * [My2FAService.SETUP_2FA_MINUTES] minutes): a hijacked session alone must not yield a lasting access.
     */
    @AccessChecked("Own user only (the owner is the logged-in user); no restricted/demo user; fresh 2FA required")
    @PostMapping("create")
    fun create(@RequestBody data: CreateData): ResponseEntity<*> {
        // A demo account is shared: a key would outlive the visitor's session.
        accessChecker.checkRestrictedOrDemoUser()
        val user = ThreadLocalUserContext.requiredLoggedInUser
        val errors = mutableListOf<ValidationError>()
        val validUntil = data.validUntil?.trim()?.ifEmpty { null }?.let {
            try {
                LocalDate.parse(it)
            } catch (ex: DateTimeParseException) {
                errors.add(ValidationError(translate("user.apiKey.error.invalidDate"), "validUntil"))
                null
            }
        }
        val scopes = data.scopes?.mapNotNull { name -> ApiKeyScope.entries.find { it.name == name } }?.toSet() ?: emptySet()
        data.scopes?.filter { name -> ApiKeyScope.entries.none { it.name == name } }?.forEach { name ->
            // Never silently dropped: the key would get less than asked for, without the client noticing.
            log.warn { "User #${user.id} posted unknown api key scope '${name.take(100)}'." }
            errors.add(ValidationError(translateMsg("user.apiKey.error.unknownScope", name.take(100)), "scopes"))
        }
        val createData = ApiKeyService.CreateData(
            name = data.name,
            validUntil = validUntil,
            scopes = scopes,
            allowedIps = data.allowedIps,
        )
        val unparsableDate = errors.any { it.fieldId == "validUntil" }
        apiKeyService.validate(user, createData)
            // An unparsable date is already reported, not as missing as well:
            .filterNot { unparsableDate && it.field == "validUntil" }
            .forEach { errors.add(ValidationError(translateMsg(it.i18nKey, *it.params), it.field)) }
        if (errors.isNotEmpty()) {
            return ResponseEntity(ResponseAction(validationErrors = errors), HttpStatus.NOT_ACCEPTABLE)
        }
        if (!my2FAService.checkLastSuccessful2FAForSetup()) {
            // projectforge-next answers with its 2FA dialog and repeats the request.
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(TwoFactorRequired(expiryMillis = My2FAService.SETUP_2FA_MINUTES * TimeUnit.MINUTE.millis))
        }
        val (entry, key) = apiKeyService.create(user, createData)
        return ResponseEntity.ok(CreateResult(key, ApiKeyDTO.of(entry, apiKeyService), getKeys()))
    }

    /**
     * Revokes a key of the logged-in user.
     *
     * @return The remaining keys.
     */
    @AccessChecked("Own user only (deletes only the logged-in user's api keys); no restricted/demo user")
    @PostMapping("revoke")
    fun revoke(@RequestParam("id") id: Long): List<ApiKeyDTO> {
        accessChecker.checkRestrictedOrDemoUser()
        apiKeyService.revokeOwn(ThreadLocalUserContext.requiredLoggedInUser, id)
        return getKeys()
    }

    private fun getKeys(): List<ApiKeyDTO> {
        return apiKeyService.listByUser(ThreadLocalUserContext.loggedInUserId).map { ApiKeyDTO.of(it, apiKeyService) }
    }
}
