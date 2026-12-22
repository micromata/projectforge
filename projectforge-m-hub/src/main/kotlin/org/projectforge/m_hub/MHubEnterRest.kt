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
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.projectforge.business.user.UserDao
import org.projectforge.framework.persistence.user.api.UserContext
import org.projectforge.login.LoginService
import org.projectforge.m_hub.contract.TenantStatus
import org.projectforge.m_hub.persistence.MHubStore
import org.projectforge.rest.core.AccessChecked
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.Collections

private val log = KotlinLogging.logger {}

/**
 * The end of the login handover (mode connector): the page of the connector posts the ticket of the user here, on the
 * same origin (`POST /auth/m-hub/enter`, a form with `ticket`); ProjectForge redeems it once and logs the user in with
 * a new session, then 303 to the target of the launch.
 */
@RestController
@AccessChecked("PUBLIC: a ticket of the connector, single use, posted from the same origin (MHubEnterRest.enter)")
class MHubEnterRest {
    @Autowired
    private lateinit var service: MHubService

    @Autowired
    private lateinit var tickets: MHubTicketService

    @Autowired
    private lateinit var store: MHubStore

    @Autowired
    private lateinit var userDao: UserDao

    @PostMapping(PATH)
    fun enter(request: HttpServletRequest, response: HttpServletResponse) {
        val requestId = MHubHttp.requestId(request, response)
        if (!service.connector) return MHubHttp.error(response, 404, "not_found")
        response.setHeader("Referrer-Policy", "no-referrer")
        val target = try {
            enter(request)
        } catch (ex: Exception) {
            log.error(ex) { "Enter [$requestId] failed: ${ex.message}" }
            return page(response, 503)
        }
        if (target == null) return page(response, 400)
        response.status = HttpServletResponse.SC_SEE_OTHER
        response.setHeader("Location", target)
    }

    private fun page(response: HttpServletResponse, status: Int) {
        response.status = status
        response.contentType = "text/html; charset=utf-8"
        response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
        response.setHeader("Cache-Control", "no-store")
        response.writer.write(
            """<!doctype html><html lang="en"><head><meta charset="utf-8"><title>Login</title></head>""" +
                    """<body><p>The login failed. Please start again at the Micromata Hub.</p></body></html>"""
        )
    }

    /** The target, or null if refused (the reason logged). */
    private fun enter(request: HttpServletRequest): String? {
        if (!sameOrigin(request)) return refused("not posted from the same origin")
        if (LaunchRules.queryHas(request.queryString, "ticket")) return refused("the ticket in the url")
        val type = request.contentType?.substringBefore(';')?.trim()
        if (!type.equals("application/x-www-form-urlencoded", ignoreCase = true)) return refused("not a form")
        val bytes = MHubHttp.body(request, LaunchRules.MAX_BODY) ?: return refused("a body of more than 8 KB")
        val form = LaunchRules.parseForm(String(bytes, Charsets.US_ASCII)) ?: return refused("the form malformed")
        val values = form["ticket"].orEmpty()
        if (values.size != 1) return refused("${values.size} tickets")
        val ticket = tickets.redeem(values[0]) ?: return refused("the ticket unknown, used or expired")
        if (store.currentTenant()?.status != TenantStatus.ACTIVE) return refused("the tenant not active")
        if (ticket.sid != null && store.isLoggedOut(ticket.sid, null, null)) return refused("the session of the Hub ended")
        val user = userDao.getUserByIdpExternalId(ticket.userExternalId)
        if (user == null || user.deleted || user.deactivated) return refused("the user not active")
        LoginService.internalLogin(request, UserContext(user))
        request.getSession(false)?.let { session ->
            session.setAttribute(MHubSessionCheck.USER, ticket.userExternalId)
            ticket.sid?.let { session.setAttribute(MHubSessionCheck.SID, it) }
            session.setAttribute(MHubSessionCheck.LOGIN_AT, System.currentTimeMillis())
        }
        log.info { "Hub user ${ticket.userExternalId} logged in as '${user.username}' by the connector." }
        return LaunchRules.target("/", ticket.target)
    }

    private fun refused(reason: String): String? {
        log.info { "Enter refused: $reason" }
        return null
    }

    companion object {
        const val PATH = "/auth/m-hub/enter"

        /**
         * Whether the form comes from a page of the same origin: `Sec-Fetch-Site: same-origin`, or, without it, an
         * `Origin` whose host and port are those of the request (`Host`); never without both (login CSRF: a ticket of
         * another's account posted from another site).
         */
        fun sameOrigin(request: HttpServletRequest): Boolean {
            val site = request.getHeader("Sec-Fetch-Site")
            if (site != null) return site == "same-origin"
            val origins = Collections.list(request.getHeaders("Origin") ?: Collections.emptyEnumeration())
            val origin = origins.singleOrNull() ?: return false
            val host = request.getHeader("Host") ?: return false
            return try {
                URI(origin).rawAuthority.equals(host, ignoreCase = true)
            } catch (ex: Exception) {
                false
            }
        }
    }
}
