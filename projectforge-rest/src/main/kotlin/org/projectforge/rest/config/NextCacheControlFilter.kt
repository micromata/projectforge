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

import jakarta.servlet.Filter
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.servlet.http.HttpServletResponseWrapper
import org.projectforge.Constants
import org.projectforge.plugins.core.PluginFrontend

/**
 * Cache headers of projectforge-next (`/next/` static export):
 * - the hashed assets (`_next/static/`) never change under their name: cached for a year, `immutable`;
 * - everything else (the html of the pages, the RSC payloads `__next.*.txt` of a client navigation, the build id)
 *   is `no-cache`, i.e. revalidated on every load. Without a header the browser cached it heuristically (from
 *   `Last-Modified`), and a reload after a deploy could still bring up the old frontend.
 *
 * The plugin assets (`plugins-assets/`, versioned directories) are left alone. Registered after the `expire` filter
 * (`*.js`, `*.css`), which it overrides here.
 */
class NextCacheControlFilter : Filter {
    override fun doFilter(request: ServletRequest, response: ServletResponse, chain: FilterChain) {
        val cacheControl = cacheControl(request as HttpServletRequest)
        if (cacheControl == null) {
            chain.doFilter(request, response)
            return
        }
        val httpResponse = response as HttpServletResponse
        httpResponse.setHeader(CACHE_CONTROL, cacheControl)
        chain.doFilter(request, if (cacheControl == IMMUTABLE) ErrorsNotCached(httpResponse) else httpResponse)
    }

    /**
     * Takes back [IMMUTABLE] for an error: a 404 of a chunk that a deploy removed would otherwise stay in the browser
     * cache for a year, also if the chunk comes back (a rollback). Set before the chain, the header must be there
     * before the body commits the response; the status comes later.
     */
    private class ErrorsNotCached(response: HttpServletResponse) : HttpServletResponseWrapper(response) {
        override fun setStatus(sc: Int) {
            if (sc >= 400) setHeader(CACHE_CONTROL, NO_STORE)
            super.setStatus(sc)
        }

        override fun sendError(sc: Int) {
            setHeader(CACHE_CONTROL, NO_STORE)
            super.sendError(sc)
        }

        override fun sendError(sc: Int, msg: String?) {
            setHeader(CACHE_CONTROL, NO_STORE)
            super.sendError(sc, msg)
        }
    }

    companion object {
        const val IMMUTABLE = "public, max-age=31536000, immutable"
        const val NO_CACHE = "no-cache"
        const val NO_STORE = "no-store"
        private const val CACHE_CONTROL = "Cache-Control"

        /** The header for the request, null to leave it as it is. */
        internal fun cacheControl(request: HttpServletRequest): String? {
            val path = request.requestURI.removePrefix(request.contextPath ?: "")
            return when {
                !path.startsWith("/${Constants.NEXT_APP_PATH}") -> null
                path.startsWith(PluginFrontend.ASSETS_URL) -> null
                path.contains("/_next/static/") -> IMMUTABLE
                else -> NO_CACHE
            }
        }
    }
}
