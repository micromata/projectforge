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

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectforge.business.user.apikey.ApiKeyAccess
import org.projectforge.business.user.apikey.ApiKeyScope
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.persistence.user.api.UserContext
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.web.method.HandlerMethod

class ApiKeyScopeInterceptorTest {
    @Suppress("unused")
    class Controller {
        @ApiKeyScopeRequired(ApiKeyScope.PROFILE_READ)
        fun withScope() = Unit

        fun withoutScope() = Unit
    }

    @ApiKeyScopeRequired(ApiKeyScope.PROFILE_READ)
    @Suppress("unused")
    class AnnotatedController {
        fun inherited() = Unit
    }

    private val interceptor = ApiKeyScopeInterceptor()

    @AfterEach
    fun cleanUp() {
        ThreadLocalUserContext.userContext = null
    }

    @Test
    fun `deny by default`() {
        setContext(setOf(ApiKeyScope.PROFILE_READ))
        assertEquals(200, call(Controller(), "withScope"))
        assertEquals(403, call(Controller(), "withoutScope"), "No @ApiKeyScopeRequired: refused.")
        assertEquals(200, call(AnnotatedController(), "inherited"), "Class annotation counts.")
        val response = MockHttpServletResponse()
        assertFalse(interceptor.preHandle(MockHttpServletRequest(), response, Any()), "Not an endpoint.")
        assertEquals(404, response.status)
    }

    @Test
    fun `a key without the scope is refused`() {
        setContext(emptySet())
        assertEquals(403, call(Controller(), "withScope"))
    }

    @Test
    fun `a request without api key in its context is refused`() {
        ThreadLocalUserContext.userContext = UserContext.createTestInstance(PFUserDO().also { it.id = 1; it.username = "u" })
        assertEquals(401, call(Controller(), "withScope"), "E.g. a session user: never through the api.")
        ThreadLocalUserContext.userContext = null
        assertEquals(401, call(Controller(), "withScope"))
    }

    private fun setContext(scopes: Set<ApiKeyScope>) {
        val context = UserContext.createTestInstance(PFUserDO().also { it.id = 1; it.username = "u" })
        context.apiKey = ApiKeyAccess(42, scopes)
        ThreadLocalUserContext.userContext = context
    }

    private fun call(bean: Any, method: String): Int {
        val response = MockHttpServletResponse()
        val handler = HandlerMethod(bean, bean::class.java.getMethod(method))
        val proceed = interceptor.preHandle(MockHttpServletRequest(), response, handler)
        assertTrue(proceed == (response.status == 200))
        return response.status
    }
}
