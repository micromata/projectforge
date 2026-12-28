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

package org.projectforge.m_hub

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

private val log = KotlinLogging.logger {}

/**
 * The routes without a session that are off in the Hub mode (contract 14.8, "Routes without a session"): `404`, no
 * handler run. Every route without a session is listed with its state in `m-hub-public-routes.txt` of the tests of
 * projectforge-application (`MHubPublicRoutesTest`), which pins this list against all endpoints.
 */
object MHubOffRoutes {
    /** An off route: every method below [prefix], or [method] at [prefix] exactly. */
    class Route(val prefix: String, val method: String? = null, val reason: String)

    val ROUTES = listOf(
        Route("/rsPublic/setup", reason = "the setup of an empty database (a public POST making an admin)"),
        Route("/rsPublic/nextPasswordReset", reason = "the password reset: no password in the Hub mode"),
        Route("/rsPublic/next2FALogin", reason = "the second factor of the password login, without a session"),
        Route("/rsPublic/nextLogin", method = "POST", reason = "the password login"),
        Route("/rsPublic/authenticationCredentials", reason = "the token of a REST client by a code of the old app"),
        Route("/rsPublic/phoneLookup", reason = "the lookup of callers by the operator's key: not listed by 14.8"),
        Route("/export/sms", reason = "the SMS gateway by the operator's key: not listed by 14.8"),
    )

    /**
     * Whether [method] at [path] is off. [path] is the decoded and normalized path of the servlet container (servlet
     * path and path info: no `;` parameters, no `..`, no double slashes), compared without case.
     */
    fun isOff(method: String, path: String): Boolean = ROUTES.any { route ->
        if (route.method == null) {
            path.startsWith(route.prefix, ignoreCase = true)
        } else {
            method.equals(route.method, ignoreCase = true) &&
                    path.removeSuffix("/").equals(route.prefix, ignoreCase = true)
        }
    }
}

/** Answers `404` for the routes of [MHubOffRoutes] in the Hub mode. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
class MHubOffRoutesFilter : OncePerRequestFilter() {
    @Autowired
    private lateinit var service: MHubService

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        if (service.enabled && MHubOffRoutes.isOff(request.method, request.servletPath + (request.pathInfo ?: ""))) {
            log.debug { "Off in the Hub mode: ${request.method} ${request.requestURI}" }
            response.sendError(HttpServletResponse.SC_NOT_FOUND)
            return
        }
        chain.doFilter(request, response)
    }
}
