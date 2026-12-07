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

package org.projectforge.rest.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

class FrontendVersionFilterTest {
    private val filter = FrontendVersionFilter { "new" }

    @Test
    fun `refuses a write of an outdated frontend`() {
        val (response, chain) = run("POST", "/rs/timesheet/save", "old")
        assertEquals(409, response.status)
        assertEquals("""{"frontendOutdated":true}""", response.contentAsString)
        assertNull(chain.request, "The request must not reach the endpoint.")
        assertEquals("new", response.getHeader(FrontendVersionFilter.HEADER))
    }

    @Test
    fun `lets a read of an outdated frontend pass and names the served build`() {
        val (response, chain) = run("GET", "/rs/timesheet/42", "old")
        assertEquals(200, response.status)
        assertNotNull(chain.request)
        assertEquals("new", response.getHeader(FrontendVersionFilter.HEADER))
    }

    @Test
    fun `lets a write of the current frontend pass`() {
        val (response, chain) = run("POST", "/rs/timesheet/save", "new")
        assertEquals(200, response.status)
        assertNotNull(chain.request)
    }

    @Test
    fun `doesn't check clients without the header`() {
        // The mobile app, scripts.
        val (response, chain) = run("POST", "/rs/timesheet/save", null)
        assertEquals(200, response.status)
        assertNotNull(chain.request)
    }

    @Test
    fun `lets login and logout of an outdated frontend pass`() {
        listOf("/rsPublic/nextLogin", "/rs/logout").forEach { uri ->
            val (response, chain) = run("POST", uri, "old")
            assertEquals(200, response.status, uri)
            assertNotNull(chain.request, uri)
            assertEquals("new", response.getHeader(FrontendVersionFilter.HEADER), uri)
        }
    }

    @Test
    fun `lets reads by POST of an outdated frontend pass`() {
        listOf("/rs/timesheet/list", "/rs/timesheet/listPage", "/rs/address/ac").forEach { uri ->
            val (response, chain) = run("POST", uri, "old")
            assertEquals(200, response.status, uri)
            assertNotNull(chain.request, uri)
        }
    }

    @Test
    fun `is off without a packaged build id`() {
        val (response, chain) = run("POST", "/rs/timesheet/save", "old", FrontendVersionFilter { null })
        assertEquals(200, response.status)
        assertNotNull(chain.request)
        assertNull(response.getHeader(FrontendVersionFilter.HEADER))
    }

    @Test
    fun `answers the current id of a rebuilt frontend`() {
        // An exploded export (a run from the IDE) rebuilt under the running server.
        var served = "old"
        val filter = FrontendVersionFilter { served }
        assertEquals(200, run("POST", "/rs/timesheet/save", "old", filter).first.status)
        served = "new"
        val (response, chain) = run("POST", "/rs/timesheet/save", "new", filter)
        assertEquals(200, response.status)
        assertNotNull(chain.request)
        assertEquals("new", response.getHeader(FrontendVersionFilter.HEADER))
        assertEquals(409, run("POST", "/rs/timesheet/save", "old", filter).first.status)
    }

    private fun run(
        method: String,
        uri: String,
        clientBuildId: String?,
        filter: FrontendVersionFilter = this.filter,
    ): Pair<MockHttpServletResponse, MockFilterChain> {
        val request = MockHttpServletRequest(method, uri)
        clientBuildId?.let { request.addHeader(FrontendVersionFilter.HEADER, it) }
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()
        filter.doFilter(request, response, chain)
        return response to chain
    }
}
