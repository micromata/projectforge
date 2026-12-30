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
import jakarta.annotation.PostConstruct
import org.projectforge.business.scripting.ScriptExecutor
import org.projectforge.m_hub.contract.PlatformVerifier
import org.projectforge.m_hub.persistence.MHubStore
import org.projectforge.plugins.core.PluginAdminService
import org.projectforge.security.CredentialMark
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.web.server.autoconfigure.ServerProperties
import org.springframework.stereotype.Service

private val log = KotlinLogging.logger {}

/**
 * The Hub mode of ProjectForge: the configuration checked at the start, the verifier of the Hub's tokens. Every
 * endpoint of this module answers 404 while the mode is off.
 */
@Service
class MHubService {
    @Autowired
    lateinit var config: MHubConfig

    @Autowired
    private lateinit var store: MHubStore

    @Autowired
    private lateinit var serverProperties: ServerProperties

    @Autowired
    private lateinit var pluginAdminService: PluginAdminService

    @Value("\${projectforge.login.handlerClass:}")
    private var loginHandlerClass: String = ""

    private var verifierInstance: PlatformVerifier? = null

    val enabled: Boolean get() = config.enabled

    /** The mode direct (the proof of concept): ProjectForge checks the Hub's tokens itself. */
    val direct: Boolean get() = config.enabled && config.mode == MHubConfig.Mode.DIRECT

    /** The mode connector: the connector of the instance drives ProjectForge by the internal interface. */
    val connector: Boolean get() = config.enabled && config.mode == MHubConfig.Mode.CONNECTOR

    /** The name of the session cookie of ProjectForge (`server.servlet.session.cookie.name`). */
    val sessionCookieName: String
        get() = serverProperties.servlet.session.cookie.name ?: DEFAULT_SESSION_COOKIE

    /** The verifier of the Hub's tokens; only in the Hub mode. */
    val verifier: PlatformVerifier
        get() = verifierInstance ?: throw IllegalStateException("The Hub mode is off.")

    /** For the tests: the Hub mode on with [verifier] (its own keys and clock). */
    internal fun enableForTest(configure: MHubConfig.() -> Unit, verifier: PlatformVerifier?) {
        config.configure()
        verifierInstance = verifier
    }

    /** The bindings of the tenants for the verifier: the states kept by the store. */
    internal fun tenantStatus(issuer: String, externalId: String) = store.tenantStatus(issuer, externalId)

    @PostConstruct
    fun initialize() {
        if (!config.enabled) return
        val errors = config.errors().toMutableList()
        if (loginHandlerClass.isNotBlank() && loginHandlerClass != "LoginDefaultHandler") {
            // The Hub is the master of the users: no LDAP or IdP sync beside it.
            errors += "projectforge.login.handlerClass=$loginHandlerClass: not with the Hub mode (LoginDefaultHandler only)"
        }
        errors += pluginErrors(pluginAdminService.availablePlugins.map { it.id })
        if (errors.isNotEmpty()) {
            throw IllegalStateException("The configuration of the Hub mode is invalid:\n${errors.joinToString("\n")}")
        }
        // No script runs in the Hub mode (contract 14.8): it runs as code in the instance, beyond any role.
        ScriptExecutor.disabled = true
        if (config.mode == MHubConfig.Mode.DIRECT) {
            verifierInstance = config.createVerifier { issuer, externalId -> store.tenantStatus(issuer, externalId) }
            log.info { "Hub mode direct: ProjectForge is the product projectforge of the issuer ${config.issuer}." }
        } else {
            // The secret checked at the start: a file the connector can't use (missing, short, open to others, as a
            // Kubernetes Secret mounted without defaultMode 0400) would refuse every call with 404 only.
            MHubInternalAuth.readSecret(java.nio.file.Path.of(config.internalSecretFile))
            // The answers to a credential taken marked for the connector (CredentialMark): it answers any other alike
            // at every host of a tenant (contract 4.1).
            CredentialMark.marked = true
            sessionCookieErrors(serverProperties.servlet.session.cookie).takeIf { it.isNotEmpty() }?.let {
                throw IllegalStateException("The session cookie of the Hub mode is invalid:\n${it.joinToString("\n")}")
            }
            if (config.internalPort == 0) {
                log.warn { "Hub mode connector: the internal interface on the application's port, protected by the secret only (projectforge.m-hub.internal-port=0): for development only." }
            }
            log.info { "Hub mode connector: ProjectForge is driven by the connector of its instance." }
        }
    }

    companion object {
        /** The session cookie of ProjectForge in the Hub mode (contract 14.8). */
        const val SESSION_COOKIE = "__Host-pf_session"

        private const val DEFAULT_SESSION_COOKIE = "JSESSIONID"

        /**
         * The plugins refused in the Hub mode: the CVE-Pilot is a product of its own at the Hub (contract 14.8, its
         * bundle), never a plugin of the tenant's ProjectForge; `cveradar` its plugin up to 9.2.23, `cvepilot` the
         * external app of its jar since (`ExternalAppRegistry`, a `PluginProvider`).
         */
        internal val REFUSED_PLUGINS = setOf("cveradar", "cvepilot")

        /** The errors of the plugins [ids] on the class path in the Hub mode: one for each of [REFUSED_PLUGINS]. */
        internal fun pluginErrors(ids: Collection<String>): List<String> = ids.filter { it in REFUSED_PLUGINS }.map {
            "the plugin $it: not with the Hub mode, a product of its own there (a boot jar without the pinned " +
                "plugins: -Ppf.pinnedPlugins=false)"
        }

        /**
         * The errors of the session cookie in the mode connector: named [SESSION_COOKIE], secure, of the path `/` (the
         * prefix `__Host-` needs both; another tenant's host of the site can't set it then).
         */
        internal fun sessionCookieErrors(cookie: org.springframework.boot.web.server.Cookie): List<String> {
            val errors = mutableListOf<String>()
            if (cookie.name != SESSION_COOKIE) errors += "server.servlet.session.cookie.name=$SESSION_COOKIE required"
            if (cookie.secure != true) errors += "server.servlet.session.cookie.secure=true required"
            if (cookie.path != null && cookie.path != "/") errors += "server.servlet.session.cookie.path: / or none"
            if (cookie.domain != null) errors += "server.servlet.session.cookie.domain: none (a __Host- cookie)"
            return errors
        }
    }
}
