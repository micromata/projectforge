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
import org.projectforge.plugins.core.AbstractPlugin
import org.projectforge.plugins.core.PluginProvider
import org.springframework.stereotype.Component

private val log = KotlinLogging.logger {}

/**
 * The external apps on the class path: one per descriptor ([ExternalAppDescriptor.PATH], one in each jar), as plugins
 * of ProjectForge ([PluginProvider]). An invalid descriptor, or a second one of the same id, is logged and left out.
 */
@Component
class ExternalAppRegistry : PluginProvider {
    val apps: List<ExternalAppPlugin> = discover(ExternalAppRegistry::class.java.classLoader).also { apps ->
        knownPrefixes = apps.flatMap { listOfNotNull(it.descriptor.prefix, it.descriptor.machinePrefix?.removeSuffix("/")) }
    }

    override val plugins: List<AbstractPlugin>
        get() = apps

    fun app(id: String): ExternalAppPlugin? = apps.firstOrNull { it.id == id }

    companion object {
        /**
         * The paths of the apps (`/<id>` and the machine prefixes, without a slash at the end): known to the
         * `LoggingFilter`, not suspicious. Static: that filter isn't a bean.
         */
        @Volatile
        var knownPrefixes: List<String> = emptyList()
            private set

        /** Whether [uri] is one of [knownPrefixes] or below one. */
        fun isKnownPath(uri: String): Boolean = knownPrefixes.any { uri == it || uri.startsWith("$it/") }

        fun discover(classLoader: ClassLoader): List<ExternalAppPlugin> {
            val apps = mutableListOf<ExternalAppPlugin>()
            for (url in classLoader.getResources(ExternalAppDescriptor.PATH).toList()) {
                val descriptor = try {
                    url.openStream().use { ExternalAppDescriptor.read(it, url.toString()) }
                } catch (ex: Exception) {
                    log.error { "External app not loaded: ${ex.message}" }
                    continue
                }
                if (apps.any { it.id == descriptor.id }) {
                    log.error { "External app '${descriptor.id}' of $url left out: the id is given by another descriptor already." }
                    continue
                }
                val other = apps.firstOrNull { descriptor.machinePrefix != null && it.descriptor.machinePrefix == descriptor.machinePrefix }
                if (other != null) {
                    log.error { "External app '${descriptor.id}' of $url left out: its machine.prefix is the one of '${other.id}'." }
                    continue
                }
                log.info { "External app found: $descriptor ($url)." }
                apps.add(ExternalAppPlugin(descriptor))
            }
            return apps
        }
    }
}
