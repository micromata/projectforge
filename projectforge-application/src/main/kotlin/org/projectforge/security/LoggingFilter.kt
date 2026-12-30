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

package org.projectforge.security

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.configuration.ConfigurationService
import org.projectforge.business.configuration.ConfigurationServiceAccessor
import org.projectforge.common.logging.*
import org.projectforge.login.LoginService
import org.projectforge.rest.utils.RequestLog
import org.projectforge.web.WebUtils
import org.projectforge.web.rest.RestAuthenticationUtils
import org.slf4j.MDC
import java.io.IOException
import java.util.concurrent.ThreadLocalRandom
import jakarta.servlet.*
import jakarta.servlet.http.HttpServletRequest
import org.projectforge.carddav.CardDavFilter
import org.projectforge.config.TomcatConfig
import org.projectforge.externalapps.ExternalAppRegistry

private val log = KotlinLogging.logger {}

/**
 * LoggingFilter called first for all requests. Puts REQUEST_ID, IP, SESSION, USER and USER_AGENT to MDC and logs access, if debug is enabled.
 * Logs also requested urls by the clients for detecting suspicious access (used by e. g. fail2ban).
 * @see ConfigurationService.accessLogConfiguration
 */
class LoggingFilter : Filter {
  private var logSessionIds: Boolean = false

  @Throws(IOException::class, ServletException::class)
  override fun doFilter(req: ServletRequest, resp: ServletResponse, chain: FilterChain) {
    val request = req as HttpServletRequest

    try {
      MDC.put(MDC_REQUEST_ID, newRequestId())
      val userAgent = request.getHeader("User-Agent")
      val sessionId = request.getSession(false)?.id
      val clientIp = WebUtils.getClientIp(request) ?: "unknown"
      MDC.put(MDC_IP, clientIp)
      val truncatedHttpSessionId = RequestLog.getTruncatedSessionId(sessionId)
      MDC.put(MDC_SESSION, truncatedHttpSessionId ?: "---")
      if (logSessionIds) {
        MDC.put(MDC_LOG_SESSIONS, " sessions=[http=$truncatedHttpSessionId]")
      }
      MDC.put(MDC_USER_AGENT, userAgent)
      val username = LoginService.getUserContext(request)?.user?.username
      MDC.put(MDC_USER, username ?: "")

      if (log.isDebugEnabled()) {
        log.debug { "doFilter " + request.requestURI + ": " + request.getSession(false)?.id }
      }
      when (ConfigurationServiceAccessor.get().accessLogConfiguration) {
        "NONE" -> {
          // Do nothing.
        }

        "ALL" -> {
          // Log all
          if (!logSuspiciousURI(request, username)) {
            // If not logged as warning (suspicious uri), then log it as info (expected access):
            SecurityLogging.logAccessInfo(request, this.javaClass)
          }
        }

        else -> {
          logSuspiciousURI(request, username)
        }
      }
      chain.doFilter(req, resp)
    } finally {
      MDC.remove(MDC_REQUEST_ID)
      MDC.remove(MDC_IP)
      MDC.remove(MDC_SESSION)
      if (logSessionIds) {
        MDC.remove(MDC_LOG_SESSIONS)
      }
      MDC.remove(MDC_USER_AGENT)
      MDC.remove(MDC_USER)
    }
  }

  init {
    logSessionIds = ConfigurationServiceAccessor.get().logSessionIds ?: false
  }

  companion object {
    /** 8 hex digits: short enough for log lines, unique enough to tell concurrent requests apart. */
    internal fun newRequestId(): String = "%08x".format(ThreadLocalRandom.current().nextInt())

    internal fun logSuspiciousURI(request: HttpServletRequest, username: String?): Boolean {
      val uri = WebUtils.getNormalizedUri(request)
      if (uri.isNullOrBlank() ||
        KNOWN_PATHES.any { uri.startsWith(it) } ||
        KNOWN_URLS.any { uri == it } ||
        ExternalAppRegistry.isKnownPath(uri) || // The pages, the API and the machine API of the external apps.
        CardDavFilter.handledByCardDavFilter(request) ||
        isMHubInternal(request)
      ) {
        return false
      }
      val user = username ?: RestAuthenticationUtils.getUserInfo(request)
      val title = if (user.isNullOrEmpty()) {
        "ANONYMOUS SUSPICIOUS REQUEST"
      } else {
        "SUSPICIOUS REQUEST BY USER: $user"
      }
      SecurityLogging.logWarn(request, this::class.java, title, logAccess = true, logSecurity = true)
      return true
    }

    /**
     * A call of the Micromata Hub's connector to the internal interface of the instance, on its port of its own (the
     * outbox every 30 s, the refresh of the sessions). Not on the port of the application (there MHubInternalPortFilter
     * answers 404 before this filter runs, unlogged: anybody may knock), nor without a port configured (development:
     * suspicious). The path as Tomcat decoded and normalized it (servlet path and path info), as
     * MHubInternalPortFilter checks it: `/internal/m-hub/%2e%2e/rs/x` is `/rs/x`. A wrong secret on that port is
     * logged by the interface itself.
     */
    internal fun isMHubInternal(request: HttpServletRequest): Boolean {
      val port = TomcatConfig.internalPort
      return port > 0 && request.localPort == port &&
          ((request.servletPath ?: "") + (request.pathInfo ?: "")).startsWith(M_HUB_INTERNAL_PATH)
    }

    private const val M_HUB_INTERNAL_PATH = "/internal/m-hub/"

    private val KNOWN_PATHES = arrayOf(
      "/rs/", // Rest services
      "/react/",
      "/next/", // Next.js app (pages, _next/static assets, RSC probes such as __next.*.txt)
      "/wa/", // Old Wicket urls, redirected into next by OrphanedLinkFilter
      "/rsPublic/", // Public rest services (no login required)
      // Rest services of plugins called with an API key instead of a login. Known, so that the request isn't taken for an
      // attack and its parameters (and with them a form body, e.g. curl --data-binary) aren't read here.
      "/rsApiKey/",
      // The api for machine clients, authenticated by the api keys of users (ApiKeyAuthenticationFilter).
      "/api/v1/",
      "/static/", // resources (css, images, js, ...)
      "/assets/", // Vite build artifacts of the React app (js, css, fonts, images)
      "/export/", // ProjectForge.ics
      "/apple-touch-icon", // Requested by Safari
      "/auth/m-hub/", // The login handover of the Micromata Hub's connector (every launch, without a session)
    )
    private val KNOWN_URLS = arrayOf(
      "/",
      "/wa", // Old Wicket start page, redirected into next
      "/next", // Next.js app start page (without trailing slash)
      "/favicon.ico",
      "/favicon.png",
      "/manifest.json", // Requested by Safari
    )
  }
}
