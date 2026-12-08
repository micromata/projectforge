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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.projectforge.rest.pub.next.LoginNextRest
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error

class SsoLoginSupportTest {
    private val repository = InMemoryClientRegistrationRepository(
        ClientRegistration.withRegistrationId("authentik")
            .clientId("pf")
            .clientSecret("secret")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
            .scope("openid", "profile")
            .authorizationUri("https://sso.example.com/authorize")
            .tokenUri("https://sso.example.com/token")
            .build()
    )

    private fun authorizationRequest(query: String?) = MockHttpServletRequest("GET", "/oauth2/authorization/authentik").also {
        it.servletPath = "/oauth2/authorization/authentik"
        if (query != null) {
            it.queryString = query
            it.setParameter(query, "")
        }
    }

    @Test
    fun `silent adds prompt=none, login prompt=login, the normal login asks as usual`() {
        val resolver = SilentSsoAuthorizationRequestResolver(repository)
        val silent = resolver.resolve(authorizationRequest("silent"))!!
        assertEquals("none", silent.additionalParameters["prompt"])
        val normal = resolver.resolve(authorizationRequest(null))!!
        assertNull(normal.additionalParameters["prompt"])
        val login = resolver.resolve(authorizationRequest("login"))!!
        assertEquals("login", login.additionalParameters["prompt"])
        for (request in listOf(silent, normal, login)) {
            assertEquals("S256", request.additionalParameters["code_challenge_method"], "PKCE")
            assertNotNull(request.additionalParameters["code_challenge"], "PKCE")
            assertNotNull(request.getAttribute<String>("code_verifier"), "PKCE")
            assertNotNull(request.getAttribute<String>("nonce"), "OIDC nonce kept")
        }
    }

    @Test
    fun `no SSO session on a silent check goes back to the login page without message`() {
        for (code in listOf("login_required", "interaction_required", "consent_required", "account_selection_required")) {
            val request = MockHttpServletRequest()
            val response = MockHttpServletResponse()
            SsoAuthenticationFailureHandler().onAuthenticationFailure(
                request, response, OAuth2AuthenticationException(OAuth2Error(code)),
            )
            assertEquals("/next/login?ssoSilent", response.redirectedUrl, code)
            assertNull(request.getSession(false)?.getAttribute(LoginNextRest.SSO_ERROR_SESSION_KEY), code)
        }
    }

    @Test
    fun `other errors go back to the login page with the message`() {
        val cases = mapOf(
            OAuth2AuthenticationException(OAuth2Error(OAuth2UserService.ERROR_USER_NOT_FOUND)) to "login.sso.error.userNotFound",
            OAuth2AuthenticationException(OAuth2Error(OAuth2UserService.ERROR_USER_DEACTIVATED)) to "login.sso.error.userDeactivated",
            OAuth2AuthenticationException(OAuth2Error("access_denied")) to "login.sso.error.accessDenied",
            OAuth2AuthenticationException(OAuth2Error("invalid_token_response")) to "login.sso.error.failed",
            BadCredentialsException("bad") to "login.sso.error.failed",
        )
        cases.forEach { (exception, i18nKey) ->
            val request = MockHttpServletRequest()
            val response = MockHttpServletResponse()
            SsoAuthenticationFailureHandler().onAuthenticationFailure(request, response, exception)
            assertEquals("/next/login?ssoError", response.redirectedUrl)
            assertEquals(i18nKey, request.getSession(false)?.getAttribute(LoginNextRest.SSO_ERROR_SESSION_KEY))
        }
    }

    @Test
    fun `success goes to the login page, which continues with the page asked for`() {
        assertEquals("/next/login?sso", OAuth2LoginSuccessHandler.SUCCESS_URL)
    }
}
