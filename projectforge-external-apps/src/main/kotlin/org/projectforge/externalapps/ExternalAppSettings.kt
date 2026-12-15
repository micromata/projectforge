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

import org.springframework.core.env.Environment
import java.io.File

/** How ProjectForge runs an app: the binary it starts (managed), a url it connects to (external), or not at all. */
enum class AppMode { OFF, MANAGED, EXTERNAL }

/**
 * The settings of an installation for an app, `projectforge.app.<id>.*` (dev-docs/external-apps.md), read on start;
 * the app's own settings are in its file (`<base dir>/apps/<id>/<id>.properties`), which ProjectForge doesn't read.
 * @param binary Managed mode: a binary of its own instead of the one of the jar (e.g. on a Mac).
 * @param url External mode: the base url of the app run elsewhere.
 * @param tokenSecret External mode: the shared secret of its tokens (managed: a new one at every start). Never shown.
 * @param roles The name of the group of ProjectForge of each role of the descriptor; a role without one: nobody.
 * @param machineAllowedNetworks The machine API from these addresses or networks only (comma separated); empty: from
 *   everywhere.
 */
class ExternalAppSettings(
    val mode: AppMode = AppMode.MANAGED,
    val binary: File? = null,
    val url: String = "",
    val tokenSecret: String = "",
    val startTimeoutSeconds: Int = DEFAULT_START_TIMEOUT_SECONDS,
    val roles: Map<String, String> = emptyMap(),
    val machineAllowedNetworks: String = "",
) {
    override fun toString(): String =
        "ExternalAppSettings(mode=$mode, binary=$binary, url=${withoutCredentials(url)}, " +
            "tokenSecret=${if (tokenSecret.isBlank()) "<none>" else "***"}, startTimeoutSeconds=$startTimeoutSeconds, roles=$roles, " +
            "machineAllowedNetworks=$machineAllowedNetworks)"

    companion object {
        const val PREFIX = "projectforge.app."

        const val DEFAULT_START_TIMEOUT_SECONDS = 30

        /**
         * The settings of [descriptor]: `mode` (`managed` by default, `external` with `url`, `off`), `binary`, `url`,
         * `tokenSecret`, `startTimeoutSeconds`, `roles.<role>`, `machine.allowedNetworks`. An invalid one is an
         * [IllegalArgumentException] (the app isn't run).
         */
        fun of(descriptor: ExternalAppDescriptor, environment: Environment): ExternalAppSettings {
            val prefix = "$PREFIX${descriptor.id}."
            fun value(name: String): String = environment.getProperty(prefix + name)?.trim().orEmpty()
            val mode = when (val mode = value("mode").lowercase()) {
                "", "managed" -> AppMode.MANAGED
                "external" -> AppMode.EXTERNAL
                "off" -> AppMode.OFF
                else -> throw IllegalArgumentException("${prefix}mode=${mode.take(20)}: managed, external or off.")
            }
            val url = value("url")
            require(mode != AppMode.EXTERNAL || url.isNotEmpty()) { "${prefix}mode=external needs ${prefix}url." }
            val timeout = value("startTimeoutSeconds").ifEmpty { "$DEFAULT_START_TIMEOUT_SECONDS" }.toIntOrNull()?.takeIf { it in 1..3600 }
                ?: throw IllegalArgumentException("${prefix}startTimeoutSeconds: 1 to 3600 seconds.")
            return ExternalAppSettings(
                mode = mode,
                binary = value("binary").ifEmpty { null }?.let { File(it) },
                url = url,
                tokenSecret = value("tokenSecret"),
                startTimeoutSeconds = timeout,
                roles = descriptor.roles.associateWith { value("roles.$it") }.filterValues { it.isNotEmpty() },
                machineAllowedNetworks = value("machine.allowedNetworks"),
            )
        }
    }
}
