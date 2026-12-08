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

package org.projectforge.security

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.user.UserDao
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.stereotype.Service

private val log = KotlinLogging.logger {}

/** Claims and error codes come from the IdP: no line breaks or control characters in the log. */
internal fun String.logSafe(): String = take(200).replace(Regex("\\p{Cntrl}"), "_")

@Service
@ConditionalOnProperty(name = ["spring.security.oauth2.client.registration.authentik.client-id"])
open class OAuth2UserService(
    private val userDao: UserDao,
) : OidcUserService() {

    @Throws(OAuth2AuthenticationException::class)
    override fun loadUser(userRequest: OidcUserRequest): OidcUser {
        val oidcUser = super.loadUser(userRequest)
        val sub = oidcUser.subject
        val preferredUsername = oidcUser.preferredUsername

        val pfUser = resolveUser(sub, preferredUsername)
        if (pfUser == null) {
            log.warn { "OAuth2 login rejected: no local user found for sub=${sub?.logSafe()}, username=${preferredUsername?.logSafe()}" }
            throw OAuth2AuthenticationException(
                OAuth2Error(ERROR_USER_NOT_FOUND, "No local user found for this identity.", null)
            )
        }
        if (pfUser.deactivated == true || !pfUser.hasSystemAccess()) {
            log.warn { "OAuth2 login rejected: user '${pfUser.username}' is deactivated or has no system access" }
            throw OAuth2AuthenticationException(
                OAuth2Error(ERROR_USER_DEACTIVATED, "User account is deactivated.", null)
            )
        }

        log.info { "OAuth2 login successful for user '${pfUser.username}' (sub=${sub?.logSafe()})" }
        return oidcUser
    }

    fun resolveUser(sub: String?, preferredUsername: String?): PFUserDO? {
        return OidcUserMatcher.resolve(userDao, sub, preferredUsername)
    }

    companion object {
        const val ERROR_USER_NOT_FOUND = "user_not_found"
        const val ERROR_USER_DEACTIVATED = "user_deactivated"
    }
}
