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
import org.junit.jupiter.api.Test
import jakarta.servlet.http.HttpServletResponse
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

class NextCacheControlFilterTest {
    @Test
    fun `hashed assets are immutable, pages are revalidated`() {
        assertEquals(NextCacheControlFilter.IMMUTABLE, of("/next/public/_next/static/chunks/abc123.js"))
        assertEquals(NextCacheControlFilter.IMMUTABLE, of("/next/_next/static/css/abc123.css"))
        assertEquals(NextCacheControlFilter.NO_CACHE, of("/next/"))
        assertEquals(NextCacheControlFilter.NO_CACHE, of("/next/book/5"))
        assertEquals(NextCacheControlFilter.NO_CACHE, of("/next/book/__next._tree.txt"))
        assertEquals(NextCacheControlFilter.NO_CACHE, of("/next/pf-build-id.txt"))
    }

    @Test
    fun `plugin assets and other paths are left alone`() {
        assertEquals(null, of("/next/plugins-assets/example/1.2.3/plugin.js"))
        assertEquals(null, of("/rs/userStatus"))
        assertEquals(null, of("/favicon.ico"))
    }

    @Test
    fun `a missing asset isn't cached`() {
        val chunk = "/next/public/_next/static/chunks/gone.js"
        assertEquals(NextCacheControlFilter.IMMUTABLE, filter(chunk, 200).getHeader("Cache-Control"))
        assertEquals(NextCacheControlFilter.NO_STORE, filter(chunk, 404).getHeader("Cache-Control"))
    }

    private fun filter(uri: String, status: Int): MockHttpServletResponse {
        val response = MockHttpServletResponse()
        val servlet = object : jakarta.servlet.http.HttpServlet() {
            override fun service(req: jakarta.servlet.ServletRequest, res: jakarta.servlet.ServletResponse) {
                if (status >= 400) (res as HttpServletResponse).sendError(status)
            }
        }
        NextCacheControlFilter().doFilter(MockHttpServletRequest("GET", uri), response, MockFilterChain(servlet))
        return response
    }

    private fun of(uri: String) = NextCacheControlFilter.cacheControl(MockHttpServletRequest("GET", uri))
}
