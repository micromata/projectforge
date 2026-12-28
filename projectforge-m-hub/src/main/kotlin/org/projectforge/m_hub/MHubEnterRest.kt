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
import org.springframework.http.ResponseCookie
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

private val log = KotlinLogging.logger {}

/**
 * The end of the login handover (mode connector, contract 14.8): the connector answers the Hub's launch with a 303 to
 * `GET /auth/m-hub/enter` and the ticket of the user in the cookie [COOKIE] (`HttpOnly`, `Secure`, `SameSite=Lax`,
 * `Path=/`); ProjectForge redeems it once, ends a session the browser already has and logs the user in with a new
 * one, then 303 to the target of the launch (the ticket's, never one of the request).
 *
 * A GET, not a form: it follows the 303 of the launch, which is cross-site, so the origin isn't checked. A login CSRF
 * isn't possible by it all the same: the ticket is only in a `__Host-` cookie, which no other origin can set, and it
 * belongs to the user whose browser launched it. The cookie is deleted at every answer, nothing is cached, no referrer
 * is sent; every refusal is a 400 (the reason in the log only).
 */
@RestController
@AccessChecked("PUBLIC: a ticket of the connector in a __Host- cookie, single use (MHubEnterRest.enter)")
class MHubEnterRest {
    @Autowired
    private lateinit var service: MHubService

    @Autowired
    private lateinit var tickets: MHubTicketService

    @Autowired
    private lateinit var store: MHubStore

    @Autowired
    private lateinit var userDao: UserDao

    @Autowired
    private lateinit var sessions: MHubSessions

    /** Every method, so that every answer deletes the cookie: only a GET redeems (not a HEAD, 405 like the others). */
    @RequestMapping(PATH)
    fun enter(request: HttpServletRequest, response: HttpServletResponse) {
        // Before anything else: the cookie never outlives this answer, whatever it is.
        response.addHeader("Set-Cookie", DELETE_COOKIE)
        response.setHeader("Cache-Control", "no-store")
        response.setHeader("Referrer-Policy", "no-referrer")
        val requestId = MHubHttp.requestId(request, response)
        if (!service.connector) return MHubHttp.error(response, 404, "not_found")
        if (request.method != "GET") {
            response.setHeader("Allow", "GET")
            return page(response, HttpServletResponse.SC_METHOD_NOT_ALLOWED)
        }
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
        if (!request.queryString.isNullOrEmpty()) return refused("a query in the url")
        val values = request.cookies.orEmpty().filter { it.name == COOKIE }
        if (values.size != 1) return refused("${values.size} cookies of the ticket")
        val ticket = tickets.redeem(values[0].value) ?: return refused("the ticket unknown, used or expired")
        if (store.currentTenant()?.status != TenantStatus.ACTIVE) return refused("the tenant not active")
        if (ticket.sid != null && store.isLoggedOut(ticket.sid, null, null)) return refused("the session of the Hub ended")
        // A logout of the user since the ticket was asked for (one racing its issue or this redemption).
        if (store.isLoggedOut(null, ticket.userExternalId, ticket.issued)) return refused("the user logged out")
        val user = userDao.getUserByIdpExternalId(ticket.userExternalId)
        if (user == null || user.deleted || user.deactivated) return refused("the user not active")
        // The sessions the browser has end here, of all its session cookies (14.8), and the new one gets a new id
        // (internalLogin invalidates the session of the request unless it is new).
        val sessionCookie = service.sessionCookieName
        request.cookies.orEmpty().filter { it.name == sessionCookie }.forEach { sessions.endSession(it.value) }
        LoginService.internalLogin(request, UserContext(user))
        request.getSession(false)?.let { session ->
            session.setAttribute(MHubSessionCheck.USER, ticket.userExternalId)
            ticket.sid?.let { session.setAttribute(MHubSessionCheck.SID, it) }
            // The login counts from the ticket's request: a logout of the user after it ends this session (one racing
            // this redemption, before the session had its attributes, isn't ended by MHubSessions.end).
            session.setAttribute(MHubSessionCheck.LOGIN_AT, ticket.issued.toEpochMilli())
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

        /** The cookie of the ticket (contract 14.8), set by the connector. */
        const val COOKIE = "__Host-pf_handover"

        /** Deletes [COOKIE]: the attributes the connector sets it with. */
        val DELETE_COOKIE = ResponseCookie.from(COOKIE, "").path("/").maxAge(0).httpOnly(true).secure(true)
            .sameSite("Lax").build().toString()
    }
}
