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


package org.projectforge.rest.api

import jakarta.servlet.FilterChain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.projectforge.business.login.LoginProtection
import org.projectforge.business.test.AbstractTestBase
import org.projectforge.business.user.apikey.ApiKeyDO
import org.projectforge.business.user.apikey.ApiKeyDao
import org.projectforge.business.user.apikey.ApiKeyScope
import org.projectforge.business.user.apikey.ApiKeyService
import org.projectforge.framework.configuration.ApplicationContextProvider
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.security.CredentialMark
import org.projectforge.web.TrustedProxies
import org.projectforge.web.WebUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import java.time.LocalDate

class ApiKeyAuthenticationFilterTest : AbstractTestBase() {
    @Autowired
    private lateinit var apiKeyService: ApiKeyService

    @Autowired
    private lateinit var apiKeyDao: ApiKeyDao

    private val filter = ApiKeyAuthenticationFilter()

    private var origTrustedProxies: TrustedProxies? = null

    @BeforeEach
    fun init() {
        ApplicationContextProvider.getApplicationContext().autowireCapableBeanFactory.autowireBean(filter)
        LoginProtection.instance().clearAll()
        origTrustedProxies = WebUtils.trustedProxies
        WebUtils.trustedProxies = TrustedProxies("127.0.0.1")
    }

    @AfterEach
    fun cleanUp() {
        apiKeyDao.listAll().forEach { apiKeyDao.delete(it.id) }
        LoginProtection.instance().clearAll()
        WebUtils.trustedProxies = origTrustedProxies!!
    }

    @Test
    fun `a valid key runs the request as its user with its scopes, the context is cleared afterwards`() {
        val key = createKey()
        var calledAs: String? = null
        var scopes: Set<ApiKeyScope>? = null
        val response = call(key) {
            calledAs = ThreadLocalUserContext.loggedInUser?.username
            scopes = ThreadLocalUserContext.userContext?.apiKey?.scopes
        }
        assertEquals(200, response.status)
        assertEquals(TEST_USER, calledAs)
        assertEquals(setOf(ApiKeyScope.PROFILE_READ), scopes)
        assertNull(ThreadLocalUserContext.userContext, "Unregistered after the request.")
    }

    @Test
    fun `without a bearer key nothing is called, a session or another scheme does not count`() {
        assertRefused(call(null), 401)
        val request = request(null)
        request.addHeader("Authorization", "PFApp something")
        assertRefused(call(request), 401)
        val basic = request(null)
        basic.addHeader("Authorization", "Basic dXNlcjpwYXNz")
        assertRefused(call(basic), 401)
    }

    @Test
    fun `unknown and expired keys are refused, but never lock the ip out of the login`() {
        val user = getUser(TEST_USER)
        val key = createKey()
        val expired = createKey()
        apiKeyDao.listByUser(user.id).find { ApiKeyDao.hash(expired) == it.keyHash }!!.let { entry ->
            persistenceService.runInTransaction { context ->
                context.em.find(ApiKeyDO::class.java, entry.id)!!.validUntil = LocalDate.now().minusDays(2)
            }
        }
        suppressErrorLogs {
            assertRefused(call(expired), 401)
        }
        suppressErrorLogs {
            repeat(3) { assertRefused(call(ApiKeyService.generateKey()), 401) }
        }
        // E.g. a forgotten script polling with a revoked key: the counter of the ip is shared with the normal login.
        assertEquals(0, failedAttempts(), "Api key failures are not counted by the LoginProtection.")
        assertEquals(200, call(key).status)
    }

    @Test
    fun `for the Hub's connector a valid key is marked, a refusal not`() {
        val key = createKey()
        try {
            CredentialMark.marked = true
            call(key).let {
                assertEquals(200, it.status)
                assertEquals("1", it.getHeader(CredentialMark.HEADER))
            }
            assertNull(call(null).getHeader(CredentialMark.HEADER))
            suppressErrorLogs {
                assertNull(call(ApiKeyService.generateKey()).getHeader(CredentialMark.HEADER))
            }
            CredentialMark.marked = false
            assertNull(call(key).getHeader(CredentialMark.HEADER), "Never outside the Hub's mode connector.")
        } finally {
            CredentialMark.marked = false
        }
    }

    @Test
    fun `allowed ips are checked against the real client address`() {
        val key = createKey(allowedIps = "192.168.1.5")
        assertEquals(200, call(request(key, remoteAddr = "192.168.1.5")).status)
        suppressErrorLogs {
            assertRefused(call(request(key, remoteAddr = "192.168.1.6")), 401)
            // X-Forwarded-For of a host that isn't a trusted proxy is ignored:
            val spoofed = request(key, remoteAddr = "192.168.1.6")
            spoofed.addHeader("X-Forwarded-For", "192.168.1.5")
            assertRefused(call(spoofed), 401)
        }
        // ...but believed if it comes from the trusted proxy:
        val proxied = request(key, remoteAddr = "127.0.0.1")
        proxied.addHeader("X-Forwarded-For", "192.168.1.5")
        assertEquals(200, call(proxied).status)
    }

    private fun createKey(allowedIps: String? = null): String {
        val user = getUser(TEST_USER)
        return apiKeyService.create(
            user,
            ApiKeyService.CreateData("test", LocalDate.now().plusDays(5), setOf(ApiKeyScope.PROFILE_READ), allowedIps),
        ).second
    }

    private fun request(key: String?, remoteAddr: String = "10.1.1.1"): MockHttpServletRequest {
        val request = MockHttpServletRequest("GET", "${ApiPaths.V1}/me")
        request.remoteAddr = remoteAddr
        key?.let { request.addHeader("Authorization", "Bearer $it") }
        return request
    }

    private fun call(key: String?, inChain: () -> Unit = {}): MockHttpServletResponse = call(request(key), inChain)

    private fun call(request: MockHttpServletRequest, inChain: () -> Unit = {}): MockHttpServletResponse {
        val response = MockHttpServletResponse()
        val chain = FilterChain { _, _ -> inChain(); chainCalled = true }
        chainCalled = false
        filter.doFilter(request, response, chain)
        return response
    }

    private var chainCalled = false

    private fun failedAttempts(): Int = LoginProtection.instance()
        .getNumberOfFailedLoginAttempts(null, "10.1.1.1")

    private fun assertRefused(response: MockHttpServletResponse, status: Int) {
        assertEquals(status, response.status)
        assertTrue(!chainCalled, "The request must not be processed.")
        assertTrue(response.contentAsString.contains("\"status\":$status"), response.contentAsString)
    }
}
