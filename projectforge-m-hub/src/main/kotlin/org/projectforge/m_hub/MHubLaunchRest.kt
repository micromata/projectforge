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
import org.projectforge.framework.persistence.user.api.UserContext
import org.projectforge.login.LoginService
import org.projectforge.m_hub.contract.Profile
import org.projectforge.m_hub.contract.TokenRefusedException
import org.projectforge.m_hub.contract.TokenUncheckedException
import org.projectforge.m_hub.persistence.MHubStore
import org.projectforge.rest.core.AccessChecked
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Duration
import java.util.Collections

private val log = KotlinLogging.logger {}

/**
 * The login handover from the Hub (contract 6.1): the Hub's page posts a launch token as a form to
 * `POST /auth/launch`; ProjectForge checks the origin and the token (once), mirrors the user and its groups, logs it in
 * with a new session and answers 303 to the target.
 */
@RestController
@AccessChecked("PUBLIC: launch token of the Hub, posted from an origin of the Hub (MHubLaunchRest.launch)")
class MHubLaunchRest {
    @Autowired
    private lateinit var service: MHubService

    @Autowired
    private lateinit var store: MHubStore

    @Autowired
    private lateinit var mirror: MHubMirrorService

    @PostMapping("/auth/launch")
    fun launch(request: HttpServletRequest, response: HttpServletResponse) {
        val requestId = MHubHttp.requestId(request, response)
        if (!service.enabled) return MHubHttp.error(response, 404, "not_found")
        response.setHeader("Referrer-Policy", "no-referrer")
        try {
            val target = launch(request)
            response.status = HttpServletResponse.SC_SEE_OTHER
            response.setHeader("Location", target)
        } catch (ex: LaunchRefusedException) {
            log.info { "Launch [$requestId] refused: ${ex.message}" }
            page(response, 400, "The login from the Micromata Hub failed. Please start again at the Hub.")
        } catch (ex: TokenRefusedException) {
            log.info { "Launch [$requestId] refused: ${ex.message}" }
            page(response, 400, "The login from the Micromata Hub failed. Please start again at the Hub.")
        } catch (ex: MirrorRefusedException) {
            log.info { "Launch [$requestId] refused: ${ex.message}" }
            page(response, 400, "The login from the Micromata Hub failed. Please start again at the Hub.")
        } catch (ex: TokenUncheckedException) {
            log.warn { "Launch [$requestId] not checked: ${ex.message}" }
            response.setHeader("Retry-After", "5")
            page(response, 503, "ProjectForge can't check the login right now. Please try again in a moment.")
        } catch (ex: Exception) {
            log.error(ex) { "Launch [$requestId] failed: ${ex.message}" }
            page(response, 503, "ProjectForge can't check the login right now. Please try again in a moment.")
        }
    }

    private fun launch(request: HttpServletRequest): String {
        val config = service.config
        val origins = Collections.list(request.getHeaders("Origin") ?: Collections.emptyEnumeration())
        if (!LaunchRules.fromPlatform(origins, request.getHeader("Sec-Fetch-Site"), config.launchOrigins)) {
            throw LaunchRefusedException("not posted from a page of the Hub (Origin $origins)")
        }
        if (LaunchRules.queryHas(request.queryString, "token")) throw LaunchRefusedException("the token in the url")
        val type = request.contentType?.substringBefore(';')?.trim()
        if (!type.equals("application/x-www-form-urlencoded", ignoreCase = true)) {
            throw LaunchRefusedException("not a form")
        }
        val bytes = MHubHttp.body(request, LaunchRules.MAX_BODY) ?: throw LaunchRefusedException("a body of more than 8 KB")
        val form = LaunchRules.parseForm(String(bytes, Charsets.US_ASCII))
            ?: throw LaunchRefusedException("the form malformed")
        val tokens = form["token"].orEmpty()
        val targets = form["target"].orEmpty()
        if (tokens.size != 1 || targets.size > 1) {
            throw LaunchRefusedException("${tokens.size} tokens, ${targets.size} targets")
        }
        val identity = service.verifier.verifyAs(tokens[0], Profile.LAUNCH)
        // Checked, so used up: a launch failing later doesn't make it valid again (contract 6.1).
        if (!store.useTokenId(identity.issuer, identity.tokenId, identity.issuedAt.plus(JTI_KEPT))) {
            throw LaunchRefusedException("the jti seen before (a replay)")
        }
        if (store.isLoggedOut(identity.sessionId.ifEmpty { null }, null, null) ||
            store.isLoggedOut(null, identity.subject, identity.issuedAt)
        ) {
            throw LaunchRefusedException("the session or the user of the Hub logged out (open point 47)")
        }
        val tenant = store.findTenant(identity.issuer, identity.tenant!!.id)
            ?: throw LaunchRefusedException("the tenant not provisioned")
        val user = mirror.mirrorUser(identity, tenant.adminGroupExternalId)
        val userContext = UserContext(user)
        LoginService.internalLogin(request, userContext)
        request.getSession(false)?.let { session ->
            session.setAttribute(MHubSessionCheck.USER, identity.subject)
            identity.sessionId.ifEmpty { null }?.let { session.setAttribute(MHubSessionCheck.SID, it) }
            session.setAttribute(MHubSessionCheck.LOGIN_AT, System.currentTimeMillis())
        }
        log.info { "Hub user ${identity.subject} logged in as '${user.username}' by a launch." }
        return LaunchRules.target("/", targets.firstOrNull())
    }

    private fun page(response: HttpServletResponse, status: Int, text: String) {
        val back = service.config.logoutUrl.ifBlank { service.config.issuer }
        response.status = status
        response.contentType = "text/html; charset=utf-8"
        response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
        response.setHeader("X-Frame-Options", "DENY")
        response.setHeader("Cache-Control", "no-store")
        response.writer.write(
            """<!doctype html><html lang="en"><head><meta charset="utf-8"><title>Login</title></head>""" +
                    """<body><p>${escape(text)} <a href="${escape(back)}">Micromata Hub</a></p></body></html>"""
        )
    }

    private fun escape(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    companion object {
        /** A launch token lives at most 30 s; its jti is kept longer (the clock leeway). */
        private val JTI_KEPT: Duration = Duration.ofMinutes(2)
    }
}

/** A launch refused for a reason of the request (logged, never answered). */
class LaunchRefusedException(message: String) : Exception(message)
