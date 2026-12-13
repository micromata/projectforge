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
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.projectforge.Constants
import org.projectforge.login.SsoLoginConfig
import org.projectforge.rest.pub.next.LoginNextRest
import org.springframework.security.core.AuthenticationException
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.web.authentication.AuthenticationFailureHandler

private val log = KotlinLogging.logger {}

/**
 * The silent check of the SSO session: `/oauth2/authorization/authentik?silent` asks the SSO server with `prompt=none`
 * (OpenID Connect Core, 3.1.2.1). With a valid session it answers as usual and the user is logged in without any input,
 * without one it answers at once with the error `login_required` instead of showing its login page
 * ([SsoAuthenticationFailureHandler] sends the user back to the login page of ProjectForge then).
 *
 * `?login` asks with `prompt=login`: the SSO server asks for the login again although its session is valid, so another
 * user may log in.
 *
 * Every request uses PKCE (RFC 7636), also for the confidential client: an intercepted authorization code is useless
 * without the verifier kept in the session.
 */
class SilentSsoAuthorizationRequestResolver(clientRegistrationRepository: ClientRegistrationRepository) :
    OAuth2AuthorizationRequestResolver {
    private val delegate = DefaultOAuth2AuthorizationRequestResolver(
        clientRegistrationRepository,
        OAuth2AuthorizationRequestRedirectFilter.DEFAULT_AUTHORIZATION_REQUEST_BASE_URI,
    ).also { it.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce()) }

    override fun resolve(request: HttpServletRequest): OAuth2AuthorizationRequest? =
        customize(request, delegate.resolve(request))

    override fun resolve(request: HttpServletRequest, clientRegistrationId: String): OAuth2AuthorizationRequest? =
        customize(request, delegate.resolve(request, clientRegistrationId))

    private fun customize(request: HttpServletRequest, authorizationRequest: OAuth2AuthorizationRequest?): OAuth2AuthorizationRequest? {
        authorizationRequest ?: return null
        val prompt = when {
            request.getParameter(SsoLoginConfig.SILENT_PARAM) != null -> "none"
            request.getParameter(SsoLoginConfig.LOGIN_PARAM) != null -> "login"
            else -> return authorizationRequest
        }
        return OAuth2AuthorizationRequest.from(authorizationRequest)
            .additionalParameters { it["prompt"] = prompt }
            .build()
    }
}

/**
 * Where a failed SSO login goes: back to the login page of ProjectForge, never to Spring's generated login page.
 *
 * - The answers of a silent check without SSO session (`login_required` etc.): `?ssoSilent`, no message, the user chooses
 *   on the login page.
 * - Any other error (e. g. no ProjectForge user for this identity, see [OAuth2UserService]): `?ssoError`, the i18n key of
 *   the message is left in the session for the login page (`LoginNextRest.getStatus`).
 *
 * Both parameters keep the login page from starting the silent check again (no loop).
 */
class SsoAuthenticationFailureHandler : AuthenticationFailureHandler {
    override fun onAuthenticationFailure(
        request: HttpServletRequest,
        response: HttpServletResponse,
        exception: AuthenticationException,
    ) {
        val errorCode = (exception as? OAuth2AuthenticationException)?.error?.errorCode
        if (errorCode in SILENT_ERRORS) {
            log.debug { "Silent SSO check: no SSO session ($errorCode)." }
            response.sendRedirect("${Constants.NEXT_LOGIN_URL}?$SSO_SILENT_PARAM")
            return
        }
        // The description tells the cause (e.g. of invalid_id_token: wrong signing algorithm, issuer, audience, clock).
        val description = (exception as? OAuth2AuthenticationException)?.error?.description ?: exception.message
        log.warn {
            "SSO login failed: ${errorCode?.logSafe() ?: exception::class.simpleName}" +
                (description?.let { " (${it.logSafe()})" } ?: "")
        }
        request.getSession(true).setAttribute(LoginNextRest.SSO_ERROR_SESSION_KEY, i18nKeyOf(errorCode))
        response.sendRedirect("${Constants.NEXT_LOGIN_URL}?$SSO_ERROR_PARAM")
    }

    companion object {
        const val SSO_SILENT_PARAM = "ssoSilent"
        const val SSO_ERROR_PARAM = "ssoError"

        /** The errors of a request with prompt=none, if the SSO server would have to ask the user. */
        internal val SILENT_ERRORS = setOf(
            "login_required", "interaction_required", "consent_required", "account_selection_required",
        )

        internal fun i18nKeyOf(errorCode: String?): String = when (errorCode) {
            OAuth2UserService.ERROR_USER_NOT_FOUND -> "login.sso.error.userNotFound"
            OAuth2UserService.ERROR_USER_DEACTIVATED -> "login.sso.error.userDeactivated"
            "access_denied" -> "login.sso.error.accessDenied"
            else -> "login.sso.error.failed"
        }
    }
}
