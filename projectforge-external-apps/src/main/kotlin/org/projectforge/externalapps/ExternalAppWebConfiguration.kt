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

package org.projectforge.externalapps

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpFilter
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.projectforge.business.user.UserGroupCache
import org.projectforge.feature.FeatureService
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.login.LoginService
import org.projectforge.rest.core.RestCsrfProtection
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Registers the proxies of the external apps: for each app its pages and API below `/<id>/` ([AppWebProxy]) and its
 * machine API below its `machine.prefix` ([AppMachineProxy]), one filter for all of them ([ExternalAppFilter]): no
 * filter of ProjectForge covers these paths (none logs the user in there, none answers them). Its paths are those of the
 * registry (no other bean needed: the filter is made when the web server is created); its proxies are made on the first
 * request, by the beans of the host then.
 */
@Configuration
open class ExternalAppWebConfiguration {
    @Autowired
    private lateinit var registry: ExternalAppRegistry

    @Autowired
    private lateinit var host: ObjectProvider<ExternalAppHost>

    @Autowired
    private lateinit var userGroupCache: ObjectProvider<UserGroupCache>

    @Autowired
    private lateinit var loginService: ObjectProvider<LoginService>

    @Autowired
    private lateinit var featureService: ObjectProvider<FeatureService>

    @Bean
    open fun externalAppFilter(): FilterRegistrationBean<ExternalAppFilter> {
        val prefixes = registry.apps.flatMap { listOfNotNull(it.descriptor.prefix, it.descriptor.machinePrefix?.removeSuffix("/")) }
        return FilterRegistrationBean(ExternalAppFilter(prefixes, ::routes)).apply {
            val patterns = prefixes.flatMap { listOf(it, "$it/*") }.distinct()
            addUrlPatterns(*patterns.toTypedArray())
            // No app: not registered at all (a registration without patterns would cover every path).
            isEnabled = patterns.isNotEmpty()
            setName("externalAppFilter")
        }
    }

    private fun routes(): List<ExternalAppFilter.Route> {
        val host = host.getObject()
        val featureService = featureService.getObject()
        val loginService = loginService.getObject()
        val userGroupCache = userGroupCache.getObject()
        return host.apps.flatMap { app ->
            val id = app.descriptor.id
            val web = AppWebProxy(
                prefix = app.descriptor.prefix,
                endpoint = { app.supervisor.endpoint },
                // isEnabled of the app's id: its menu entry, the app active.
                enabled = { featureService.isEnabled(id) },
                // The user of the session of ProjectForge (checkLogin: its stay-logged-in cookie and its second factor
                // as well) registered for the thread of the call, as the REST filter of ProjectForge does.
                login = { request, response ->
                    loginService.checkLogin(request, response)?.let { context ->
                        ThreadLocalUserContext.userContext = context
                        context.user
                    }
                },
                done = { ThreadLocalUserContext.clear() },
                roles = { host.roles(app, it) },
                groups = { userGroupCache.getUserGroups(it).orEmpty() },
                locale = { user -> user?.let { ThreadLocalUserContext.locale } },
                sameSite = RestCsrfProtection::isSameSiteRequest,
            )
            val machine = app.descriptor.machinePrefix?.let { prefix ->
                val networks = AllowedNetworks(app.settings.machineAllowedNetworks)
                ExternalAppFilter.Route(prefix, exact = false, AppMachineProxy(
                    name = app.descriptor.name,
                    prefix = prefix,
                    publicPaths = app.descriptor.machinePublic,
                    endpoint = { app.supervisor.endpoint },
                    active = { featureService.isEnabled(id) },
                    allowedFrom = { networks.allows(clientAddress(it)) },
                    clientAddress = ::clientAddress,
                ))
            }
            listOfNotNull(
                ExternalAppFilter.Route(app.descriptor.prefix, exact = true, web),
                ExternalAppFilter.Route("${app.descriptor.prefix}/", exact = false, web),
                machine,
            )
        }
    }
}

/**
 * Hands a request to the proxy of the app whose path it is ([routes], made on the first request: the longest prefix
 * first). A path of an app not run ([prefixes]: e.g. its settings invalid) answers 404 (the status only); another one
 * passes on to the chain.
 */
class ExternalAppFilter(private val prefixes: List<String>, routes: () -> List<Route>) : HttpFilter() {
    /** [exact]: the path itself only, else the paths starting with [prefix]. */
    class Route(val prefix: String, val exact: Boolean, val proxy: HttpFilter)

    private val routes by lazy { routes().sortedByDescending { it.prefix.length } }

    override fun doFilter(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val path = request.requestURI.removePrefix(request.contextPath)
        val route = routes.firstOrNull { if (it.exact) path == it.prefix else path.startsWith(it.prefix) }
        when {
            route != null -> route.proxy.doFilter(request, response, chain)
            prefixes.any { path == it || path.startsWith("$it/") } -> response.status = HttpServletResponse.SC_NOT_FOUND
            else -> chain.doFilter(request, response)
        }
    }
}
