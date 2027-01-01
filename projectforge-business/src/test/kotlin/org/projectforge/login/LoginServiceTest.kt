/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2027 Micromata GmbH, Germany (www.micromata.com)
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

package org.projectforge.login

import jakarta.servlet.http.Cookie
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.servlet.http.HttpSession
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito
import org.projectforge.business.login.LoginProtection
import org.projectforge.business.login.LoginResultStatus
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.StayLoggedInTokenDao
import org.projectforge.business.user.UserAuthenticationsService
import org.projectforge.business.user.UserGroupCache
import org.springframework.beans.factory.annotation.Autowired
import java.util.Date

class LoginServiceTest : AbstractTestBase() {
    @Autowired
    private lateinit var loginService: LoginService

    @Autowired
    private lateinit var ssoLoginConfig: SsoLoginConfig

    @Autowired
    private lateinit var stayLoggedInTokenDao: StayLoggedInTokenDao

    @Autowired
    private lateinit var userAuthenticationsService: UserAuthenticationsService

    /**
     * The password alone doesn't earn a 30 day cookie: whoever aborts the second factor mustn't walk away with
     * one. The wish is parked in the session and redeemed by [LoginService.onSecondFactorSucceeded].
     */
    @Test
    fun stayLoggedInCookieOnlyAfter2FATest() {
        val user = getUser(TEST_USER)
        val userId = user.id!!
        logon(TEST_USER)
        // Makes 2FA mandatory right after the login, see LoginService.check2FARequiredAfterLogin:
        userAuthenticationsService.createNewAuthenticatorToken()
        logoff()
        stayLoggedInTokenDao.deleteAll(userId)
        try {
            val request = mockRequest()
            val response = Mockito.mock(HttpServletResponse::class.java)
            val loginData = LoginData(TEST_USER, TEST_USER_PASSWORD.copyOf(), stayLoggedIn = true)
            Assertions.assertEquals(LoginResultStatus.SUCCESS, loginService.authenticate(request, response, loginData))
            Assertions.assertNull(stayLoggedInCookie(response), "2FA pending: no cookie yet.")
            Assertions.assertTrue(
                stayLoggedInTokenDao.getEntries(userId).isEmpty(),
                "2FA pending: no token in the database either (an aborted 2FA leaves nothing behind).",
            )

            // The second factor was checked successfully (My2FAServicesRest.updateCookieAndSession):
            loginService.onSecondFactorSucceeded(request, response)
            // The session gained privileges, so it gets a new id (session fixation):
            Mockito.verify(request).changeSessionId()
            val cookie = stayLoggedInCookie(response)
            Assertions.assertNotNull(cookie, "Cookie is issued after the second factor.")
            Assertions.assertEquals(userId, stayLoggedInTokenDao.getValidToken(cookie!!.value)?.user?.id)

            // Consumed: a later in-session 2FA check must not hand out a second cookie.
            val response2 = Mockito.mock(HttpServletResponse::class.java)
            loginService.onSecondFactorSucceeded(request, response2)
            Assertions.assertNull(stayLoggedInCookie(response2), "The wish is redeemed only once.")
            Assertions.assertEquals(1, stayLoggedInTokenDao.getEntries(userId).size)
        } finally {
            stayLoggedInTokenDao.deleteAll(userId)
            logon(TEST_USER)
            userAuthenticationsService.clearAuthenticatorToken()
            logoff()
        }
    }

    /**
     * Without a pending second factor the cookie comes right away - and only if the user asked for it.
     */
    @Test
    fun stayLoggedInCookieWithout2FATest() {
        val userId = getUser(TEST_USER).id!!
        stayLoggedInTokenDao.deleteAll(userId)
        try {
            var response = Mockito.mock(HttpServletResponse::class.java)
            loginService.authenticate(
                mockRequest(),
                response,
                LoginData(TEST_USER, TEST_USER_PASSWORD.copyOf(), stayLoggedIn = true),
            )
            Assertions.assertNotNull(stayLoggedInCookie(response), "No 2FA pending: cookie right away.")
            Assertions.assertEquals(1, stayLoggedInTokenDao.getEntries(userId).size)

            response = Mockito.mock(HttpServletResponse::class.java)
            loginService.authenticate(
                mockRequest(),
                response,
                LoginData(TEST_USER, TEST_USER_PASSWORD.copyOf(), stayLoggedIn = false),
            )
            Assertions.assertNull(stayLoggedInCookie(response), "Not asked for, so no cookie.")
            Assertions.assertEquals(1, stayLoggedInTokenDao.getEntries(userId).size, "... and no second device.")
        } finally {
            stayLoggedInTokenDao.deleteAll(userId)
        }
    }

    /**
     * A password change (here: of the cached user, as another device or an admin would cause it) ends every
     * session that was logged in before, the session of the change itself excepted.
     */
    @Test
    fun passwordChangeEndsOtherSessionsTest() {
        val userGroupCache = UserGroupCache.getInstance()
        try {
            val request = mockRequest()
            val otherRequest = mockRequest()
            val response = Mockito.mock(HttpServletResponse::class.java)
            for (r in listOf(request, otherRequest)) {
                loginService.authenticate(r, response, LoginData(TEST_USER, TEST_USER_PASSWORD.copyOf()))
                Assertions.assertNotNull(loginService.checkLogin(r, response))
            }
            // Fetched after the logins: they expire the cache (last login), which then holds a new user object.
            userGroupCache.getUser(getUser(TEST_USER).id)!!.lastPasswordChange = Date()
            // The session of the change keeps going (ChangePasswordRest), the other one ends:
            LoginService.getUserContext(request)!!.acceptOwnPasswordChange()
            Assertions.assertNotNull(loginService.checkLogin(request, response))
            Assertions.assertNull(loginService.checkLogin(otherRequest, response))
        } finally {
            userGroupCache.setExpired() // Drops the faked password change.
        }
    }

    /**
     * SSO only (projectforge.login.sso.passwordLogin=false): the password login is refused for an ordinary user, and
     * allowed for the users of the emergency access (passwordLoginUsers). Without OAuth2 client the switch has no effect.
     */
    @Test
    fun passwordLoginDisabledBySsoTest() {
        val response = Mockito.mock(HttpServletResponse::class.java)
        fun login(username: String, password: CharArray) =
            loginService.authenticate(mockRequest(), response, LoginData(username, password.copyOf()))
        val saved = Triple(ssoLoginConfig.clientId, ssoLoginConfig.passwordLoginProperty, ssoLoginConfig.passwordLoginUsersProperty)
        try {
            ssoLoginConfig.passwordLoginProperty = false
            ssoLoginConfig.passwordLoginUsersProperty = " $TEST_ADMIN_USER , other"
            // No OAuth2 client: the password login can't be switched off (nobody could log in).
            ssoLoginConfig.clientId = ""
            Assertions.assertEquals(LoginResultStatus.SUCCESS, login(TEST_USER, TEST_USER_PASSWORD))

            ssoLoginConfig.clientId = "pf-client"
            // Refused, but answered like a wrong password: the emergency users can't be told from the others.
            Assertions.assertEquals(LoginResultStatus.FAILED, login(TEST_USER, TEST_USER_PASSWORD))
            Assertions.assertEquals(1, LoginProtection.instance().getNumberOfFailedLoginAttempts(TEST_USER, null))
            Assertions.assertEquals(LoginResultStatus.SUCCESS, login(TEST_ADMIN_USER, TEST_ADMIN_USER_PASSWORD))
            // The emergency access still checks the password:
            Assertions.assertEquals(LoginResultStatus.FAILED, login(TEST_ADMIN_USER, "wrong".toCharArray()))

            // The failed attempts above delay further logins, as wrong passwords do:
            Assertions.assertEquals(LoginResultStatus.LOGIN_TIME_OFFSET, login(TEST_USER, TEST_USER_PASSWORD))
            LoginProtection.instance().clearAll()

            ssoLoginConfig.passwordLoginProperty = true
            Assertions.assertEquals(LoginResultStatus.SUCCESS, login(TEST_USER, TEST_USER_PASSWORD))
        } finally {
            ssoLoginConfig.clientId = saved.first
            ssoLoginConfig.passwordLoginProperty = saved.second
            ssoLoginConfig.passwordLoginUsersProperty = saved.third
            LoginProtection.instance().clearAll()
        }
    }

    /** The Hub mode logs in by the Hub only (contract 14.8): a stay-logged-in cookie of before is not taken. */
    @Test
    fun stayLoggedInCookieRefusedInHubModeTest() {
        val userId = getUser(TEST_USER).id!!
        stayLoggedInTokenDao.deleteAll(userId)
        try {
            val response = Mockito.mock(HttpServletResponse::class.java)
            loginService.authenticate(
                mockRequest(),
                response,
                LoginData(TEST_USER, TEST_USER_PASSWORD.copyOf(), stayLoggedIn = true),
            )
            val cookie = stayLoggedInCookie(response)!!
            fun withCookie(): HttpServletRequest =
                mockRequest().also { Mockito.`when`(it.cookies).thenReturn(arrayOf(Cookie(cookie.name, cookie.value))) }
            Assertions.assertNotNull(
                loginService.checkLogin(withCookie(), Mockito.mock(HttpServletResponse::class.java)),
                "Without the Hub mode the cookie logs in.",
            )
            ssoLoginConfig.hubMode = true
            Assertions.assertNull(loginService.checkLogin(withCookie(), Mockito.mock(HttpServletResponse::class.java)))
        } finally {
            ssoLoginConfig.hubMode = false
            stayLoggedInTokenDao.deleteAll(userId)
        }
    }

    /** Empty credentials are a failed login, not an exception (a 500 before). */
    @Test
    fun emptyCredentialsTest() {
        val response = Mockito.mock(HttpServletResponse::class.java)
        fun login(username: String?, password: CharArray?) =
            loginService.authenticate(mockRequest(), response, LoginData(username, password))
        try {
            Assertions.assertEquals(LoginResultStatus.FAILED, login(TEST_USER, CharArray(0)))
            Assertions.assertEquals(LoginResultStatus.FAILED, login("", TEST_USER_PASSWORD.copyOf()))
            Assertions.assertEquals(LoginResultStatus.FAILED, login(" ", TEST_USER_PASSWORD.copyOf()))
            Assertions.assertEquals(LoginResultStatus.FAILED, login(null, null))
        } finally {
            LoginProtection.instance().clearAll()
        }
    }

    private fun stayLoggedInCookie(response: HttpServletResponse): Cookie? {
        val captor = ArgumentCaptor.forClass(Cookie::class.java)
        Mockito.verify(response, Mockito.atLeast(0)).addCookie(captor.capture())
        return captor.allValues.lastOrNull { it.name == "stayLoggedIn" && !it.value.isNullOrBlank() }
    }

    /**
     * A request with a session that really keeps its attributes: [LoginService] parks the stay-logged-in wish
     * there and reads the user context back out of it.
     */
    private fun mockRequest(): HttpServletRequest {
        val attributes = mutableMapOf<String, Any?>()
        val session = Mockito.mock(HttpSession::class.java)
        Mockito.`when`(session.isNew).thenReturn(true) // Otherwise internalLogin invalidates the mock.
        Mockito.`when`(session.getAttribute(Mockito.anyString())).thenAnswer { attributes[it.arguments[0] as String] }
        Mockito.`when`(session.setAttribute(Mockito.anyString(), Mockito.any()))
            .thenAnswer { attributes[it.arguments[0] as String] = it.arguments[1]; null }
        Mockito.`when`(session.removeAttribute(Mockito.anyString()))
            .thenAnswer { attributes.remove(it.arguments[0] as String); null }
        val request = Mockito.mock(HttpServletRequest::class.java)
        Mockito.`when`(request.getSession(Mockito.anyBoolean())).thenReturn(session)
        Mockito.`when`(request.getSession()).thenReturn(session)
        return request
    }
}
