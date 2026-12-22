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

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.Constants
import org.projectforge.framework.persistence.user.api.UserContext
import org.projectforge.login.LoginService
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.security.core.Authentication
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.security.web.authentication.AuthenticationSuccessHandler
import org.springframework.security.web.context.HttpSessionSecurityContextRepository
import org.springframework.stereotype.Component

private val log = KotlinLogging.logger {}

@Component
@ConditionalOnProperty(name = ["spring.security.oauth2.client.registration.authentik.client-id"])
open class OAuth2LoginSuccessHandler(
    private val oAuth2UserService: OAuth2UserService,
    private val my2FARequestConfiguration: My2FARequestConfiguration,
) : AuthenticationSuccessHandler {

    override fun onAuthenticationSuccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authentication: Authentication,
    ) {
        val oidcUser = authentication.principal as OidcUser
        val pfUser = oAuth2UserService.resolveUser(oidcUser.subject, oidcUser.preferredUsername)
        if (pfUser == null) {
            log.error { "OAuth2 success handler: user not found (should not happen after UserService validation)" }
            response.sendRedirect("${Constants.NEXT_LOGIN_URL}?${SsoAuthenticationFailureHandler.SSO_ERROR_PARAM}")
            return
        }
        // A session logged in already (e.g. the app login asks the SSO server silently for its second factor): never
        // switched to another user without a word, the user logs out first ("other user").
        val previous = LoginService.getUserContext(request)
        val previousUser = previous?.user
        if (previousUser != null && previousUser.id != pfUser.id) {
            log.warn {
                "SSO login of user '${pfUser.username}' in the session of user '${previousUser.username}': ignored, the session stays."
            }
            // Spring's authentication of the other identity isn't kept in the session either.
            SecurityContextHolder.clearContext()
            request.getSession(false)?.removeAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)
            response.sendRedirect(SUCCESS_URL)
            return
        }
        val userContext = UserContext(pfUser)
        // The SSO login counts as a second factor, if the SSO server says it authenticated with one (amr) and when (auth_time).
        val amr = (oidcUser.getClaim<Any>("amr") as? Collection<*>)?.map { it.toString() }
        val authTime = oidcUser.authenticatedAt?.toEpochMilli()
        val last2FA = my2FARequestConfiguration.getLastSuccessful2FAAfterSsoLogin(pfUser.username, amr, authTime)
        // The same user logged in already: a newer second factor of the session isn't lost by the new session. Not the one
        // of an app's web session (its app token's), the new session is a browser session.
        val previous2FA = if (LoginService.isAppWebSession(request)) null else previous?.lastSuccessful2FA
        mergeLastSuccessful2FA(previous2FA, last2FA)?.let {
            userContext.lastSuccessful2FA = it
        }
        if (my2FARequestConfiguration.ssoLoginCountsAs2FA) {
            // Shows, whether the SSO server sends what projectforge.2fa.ssoAmrValues expects (amr and auth_time).
            val authTimeAge = authTime?.let { "auth_time ${(System.currentTimeMillis() - it) / 1000}s ago" } ?: "no auth_time"
            val amrText = amr?.joinToString(",")?.logSafe() ?: "no amr"
            log.info {
                "SSO login of user '${pfUser.username}' ${if (last2FA != null) "counts" else "doesn't count"} as second factor " +
                    "(amr: $amrText, $authTimeAge)."
            }
        }
        LoginService.internalLogin(request, userContext)
        log.info { "OAuth2 session established for user '${pfUser.username}'" }
        // To the login page, which is logged in now: it continues with the page the user asked for (kept by the browser,
        // the session was rotated by internalLogin) or with the start page.
        response.sendRedirect(SUCCESS_URL)
    }

    companion object {
        /** `/next/login?sso`: the login page knows that it comes back from the SSO login. */
        const val SUCCESS_URL = "${Constants.NEXT_LOGIN_URL}?sso"

        /**
         * The second factor of the new session: the later one of the session of the same user logged in before
         * ([previous]) and of the SSO login ([sso], null if it doesn't count as one).
         */
        internal fun mergeLastSuccessful2FA(previous: Long?, sso: Long?): Long? = listOfNotNull(previous, sso).maxOrNull()
    }
}
