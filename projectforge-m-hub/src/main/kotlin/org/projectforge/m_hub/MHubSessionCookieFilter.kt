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
 * The mode connector refuses a request with more than one session cookie (contract 14.8; which of them the container
 * takes is its choice, and another of the site's hosts could have planted one beside the own): 400, except at the
 * login handover ([MHubEnterRest]), which ends the sessions of all of them.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
class MHubSessionCookieFilter : OncePerRequestFilter() {
    @Autowired
    private lateinit var service: MHubService

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        if (service.connector && request.requestURI != MHubEnterRest.PATH) {
            val name = service.sessionCookieName
            if (request.cookies.orEmpty().count { it.name == name } > 1) {
                log.info { "Request refused: more than one session cookie (${request.method} ${request.requestURI})." }
                response.sendError(HttpServletResponse.SC_BAD_REQUEST)
                return
            }
        }
        chain.doFilter(request, response)
    }
}
