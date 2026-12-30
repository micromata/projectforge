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

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.Filter
import jakarta.servlet.FilterChain
import jakarta.servlet.FilterConfig
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.projectforge.SystemStatus
import org.projectforge.business.user.apikey.ApiKeyService
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.persistence.user.api.UserContext
import org.projectforge.security.CredentialMark
import org.projectforge.security.RegisterUser4Thread
import org.projectforge.security.SecurityLogging
import org.projectforge.web.WebUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.web.context.support.WebApplicationContextUtils

private val log = KotlinLogging.logger {}

/**
 * Authenticates every request of the api ([ApiPaths.V1]) by an api key, `Authorization: Bearer pf_...`, and by
 * nothing else: a session cookie, the token of the app or of a rest client are ignored here. Vice versa an api key
 * is accepted nowhere else (`/rs`, DAV, calendar export know nothing of it).
 *
 * No session is created and none is used, so there is no CSRF risk: a foreign page can't make a browser send an
 * `Authorization` header (that would need CORS, which ProjectForge doesn't allow).
 *
 * Failed authentications are logged (security log), but deliberately not counted by
 * [org.projectforge.business.login.LoginProtection]: a key is 256 bits of randomness, so guessing one is hopeless
 * anyway, while the per ip counter there is shared with the normal login. A forgotten script polling with a revoked
 * key would otherwise lock everybody behind the same NAT out of the login (and valid keys out of the api).
 *
 * The request runs with a fresh [UserContext] of the key's user, carrying the key's effective scopes
 * ([UserContext.apiKey]). Which scope an endpoint needs is checked by [ApiKeyScopeInterceptor].
 */
class ApiKeyAuthenticationFilter : Filter {
    @Autowired
    private lateinit var apiKeyService: ApiKeyService

    @Autowired
    private lateinit var systemStatus: SystemStatus

    override fun init(filterConfig: FilterConfig) {
        WebApplicationContextUtils.getRequiredWebApplicationContext(filterConfig.servletContext)
            .autowireCapableBeanFactory.autowireBean(this)
    }

    override fun doFilter(req: ServletRequest, resp: ServletResponse, chain: FilterChain) {
        val request = req as HttpServletRequest
        val response = resp as HttpServletResponse
        ThreadLocalUserContext.userContext?.let { userContext ->
            // Paranoia: a context left over by another request of this thread must never be used.
            SecurityLogging.logSecurityWarn(request, this::class.java, "UserContext in ThreadLocal is given on request start!!!!!: ${userContext.user}")
            ThreadLocalUserContext.userContext = null
        }
        // The normalized path of the container (servlet path and path info), not the raw request uri: a "/.." can't
        // make another path of the api look like one of the platform.
        if (ApiPaths.isPlatformPath(request.servletPath + (request.pathInfo ?: ""))) {
            // The platform contract (Micromata Hub): authenticated by the Hub's tokens in its endpoints, never as a user.
            chain.doFilter(request, response)
            return
        }
        if (!systemStatus.upAndRunning) {
            ApiResponses.sendError(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "System isn't up and running (start-up phase or maintenance mode).")
            return
        }
        val clientIp = WebUtils.getClientIp(request)
        val key = getBearerToken(request)
        if (key == null) {
            response.setHeader("WWW-Authenticate", "Bearer")
            ApiResponses.sendError(response, HttpServletResponse.SC_UNAUTHORIZED, "Api key required: 'Authorization: Bearer <api key>'.")
            return
        }
        when (val result = apiKeyService.authenticate(key, clientIp)) {
            is ApiKeyService.AuthResult.Failure -> {
                val msg = "Api key authentication failed for ${request.method} ${request.requestURI} from $clientIp: ${result.reason}"
                log.warn { msg }
                SecurityLogging.logSecurityWarn(request, this::class.java, "API KEY AUTHENTICATION FAILED", msg)
                response.setHeader("WWW-Authenticate", "Bearer error=\"invalid_token\"")
                ApiResponses.sendError(response, HttpServletResponse.SC_UNAUTHORIZED, "Invalid api key.")
            }

            is ApiKeyService.AuthResult.Success -> {
                CredentialMark.authenticated(response)
                val userContext = UserContext(result.user)
                userContext.apiKey = result.access
                userContext.loggedInByAuthenticationToken = true
                try {
                    RegisterUser4Thread.registerUser(userContext)
                    log.info { "User: ${result.user.username} calls api ${request.method} ${request.requestURI} with ${result.access} from ip: $clientIp" }
                    chain.doFilter(request, response)
                } finally {
                    RegisterUser4Thread.unregister()
                }
            }
        }
    }

    companion object {
        private const val BEARER = "Bearer "

        /**
         * @return The token of an `Authorization: Bearer <token>` header, or null if there is none.
         */
        fun getBearerToken(request: HttpServletRequest): String? {
            val header = request.getHeader("Authorization") ?: return null
            if (!header.startsWith(BEARER, ignoreCase = true)) {
                return null
            }
            return header.substring(BEARER.length).trim().ifEmpty { null }
        }
    }
}
