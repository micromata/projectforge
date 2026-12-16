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

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.business.configuration.ConfigurationService
import org.projectforge.business.user.UserGroupCache
import org.projectforge.framework.integration.SubsystemStatusProvider
import org.projectforge.framework.integration.SubsystemStatusProviders
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.feature.FeatureService
import org.projectforge.plugins.core.PluginAdminService
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.SmartLifecycle
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import java.io.File

private val log = KotlinLogging.logger {}

/**
 * The host of the external apps (dev-docs/external-apps.md): for each app of the [ExternalAppRegistry] its settings,
 * its supervision ([AppSupervisor], started once with ProjectForge, not on the gateway, and stopped first on its
 * shutdown, the last phase of [SmartLifecycle]), the roles of a user in it, its tile on the system status. An app whose settings are invalid isn't
 * run (logged).
 */
@Component
class ExternalAppHost : SmartLifecycle, SubsystemStatusProviders {
    @Autowired
    private lateinit var registry: ExternalAppRegistry

    @Autowired
    private lateinit var environment: Environment

    @Autowired
    private lateinit var pluginAdminService: PluginAdminService

    @Autowired
    private lateinit var configurationService: ConfigurationService

    @Autowired
    private lateinit var userGroupCache: UserGroupCache

    @Autowired
    private lateinit var directoryData: AppDirectoryData

    @Autowired
    private lateinit var featureService: ObjectProvider<FeatureService>

    /** An app of the registry with its settings and its supervision. */
    class HostedApp internal constructor(
        val descriptor: ExternalAppDescriptor,
        val settings: ExternalAppSettings,
        val supervisor: AppSupervisor,
    )

    /** The apps of valid settings, whose id no other plugin has. */
    val apps: List<HostedApp> by lazy {
        val baseDir = File(configurationService.applicationHomeDir)
        registry.apps.mapNotNull { plugin ->
            val descriptor = plugin.descriptor
            if (pluginAdminService.availablePlugins.none { it === plugin }) {
                return@mapNotNull null // Its id taken by another plugin (logged by the PluginAdminService).
            }
            val settings = try {
                ExternalAppSettings.of(descriptor, environment)
            } catch (ex: IllegalArgumentException) {
                log.error { "External app ${descriptor.id} isn't run: ${ex.message}" }
                return@mapNotNull null
            }
            HostedApp(descriptor, settings, AppSupervisor(descriptor, settings, baseDir, { isActive(descriptor.id) }, directoryData))
        }
    }

    fun app(id: String): HostedApp? = apps.firstOrNull { it.descriptor.id == id }

    /**
     * Whether the app is switched on: its plugin active (the plugin administration, `projectforge.plugins.ensure-active`)
     * and its feature not switched off (`projectforge.features.disabled`, [FeatureService.isEnabled]). An app switched
     * off isn't run (its supervision, [AppSupervisor]), has no tile on the system status, and its pages answer 404.
     */
    fun isActive(id: String): Boolean = featureService.getObject().isEnabled(id)

    /** Where the app [id] is called by core code (e.g. a job); null while it doesn't run (or isn't ready). */
    fun endpoint(id: String): ExternalAppEndpoint? = app(id)?.supervisor?.endpoint

    /**
     * The roles of the descriptor of [app] the [user] has: those whose group (`projectforge.app.<id>.roles.<role>`, a
     * group of ProjectForge by its name) the user is a member of. A group not configured or not existing grants
     * nothing; the admin role of ProjectForge alone grants nothing. That a role includes another is the app's.
     */
    fun roles(app: HostedApp, user: PFUserDO): List<String> {
        val userId = user.id ?: return emptyList()
        return app.descriptor.roles.filter { role ->
            val group = app.settings.roles[role]?.let { userGroupCache.getGroupByName(it) }
            group?.id != null && userGroupCache.isUserMemberOfGroup(userId, group.id)
        }
    }

    override val providers: List<SubsystemStatusProvider>
        get() = apps.filter { isActive(it.descriptor.id) }.map {
            AppStatusProvider("app-${it.descriptor.id}", it.descriptor.titleKey) { it.supervisor.status }
        }

    @Value("\${projectforge.gateway.enabled:false}")
    private var gatewayMode: Boolean = false

    @Volatile
    private var running = false

    /** The supervisions are started once: after a stop (the shutdown) not again. */
    @Volatile
    private var started = false

    override fun start() {
        if (gatewayMode) {
            // The gateway serves the data transfer only (its security config denies everything else).
            log.info { "External apps aren't run on the gateway." }
            return
        }
        if (started) {
            return
        }
        started = true
        apps.forEach { it.supervisor.start() }
        running = true
    }

    override fun stop() {
        apps.forEach { it.supervisor.stop() }
        running = false
    }

    override fun isRunning(): Boolean = running
}
