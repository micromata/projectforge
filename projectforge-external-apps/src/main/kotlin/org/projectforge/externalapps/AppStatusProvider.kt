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

import org.projectforge.framework.integration.SubsystemProblemMatch
import org.projectforge.framework.integration.SubsystemState
import org.projectforge.framework.integration.SubsystemStatus
import org.projectforge.framework.integration.SubsystemStatusProvider
import java.net.URI
import java.time.Instant

/**
 * An app on the system status (the tile of the problem dashboard), while it is active and not off: healthy or not,
 * the mode, the pid and the starts (managed mode), the version, the last error. Its problems: those of the classes of
 * the host (all apps alike).
 */
internal class AppStatusProvider(
    override val id: String,
    override val titleKey: String,
    private val current: () -> AppStatus,
) : SubsystemStatusProvider {
    override val problems = SubsystemProblemMatch(locationPrefixes = listOf("AppSupervision", "AppSupervisor", "AppProcess", "AppBinary"))

    override fun status(): SubsystemStatus? = statusOf(current())

    companion object {
        internal fun statusOf(status: AppStatus): SubsystemStatus? {
            if (status.mode == AppMode.OFF) {
                return null
            }
            val state = when {
                !status.checked -> SubsystemState.UNKNOWN
                status.healthy && status.ready -> SubsystemState.OK
                status.healthy && status.notReadyReason == "starting" -> SubsystemState.UNKNOWN
                status.healthy -> SubsystemState.DEGRADED // Runs, but isn't ready (its database).
                status.pid != null -> SubsystemState.DEGRADED // Running, but the health check fails.
                else -> SubsystemState.DOWN
            }
            val detail = buildList {
                add(if (status.mode == AppMode.MANAGED) "managed" else "external")
                // The managed one on the loopback with its port; of an external url the host only (no credentials).
                status.baseUrl?.let { add(if (status.pid != null) it.removePrefix("http://") else hostOf(it)) }
                status.version?.let { add("version $it") }
                if (status.healthy && !status.ready) add("not ready: ${status.notReadyReason ?: "unknown"}")
                status.pid?.let { add("pid $it") }
                status.startedAt?.let { add("since ${Instant.ofEpochMilli(it)}") }
                if (status.mode == AppMode.MANAGED && status.starts > 1) add("${status.starts} starts")
                status.lastError?.let { add(it) }
            }.joinToString(", ")
            return SubsystemStatus(state, detail)
        }

        /** Not [SubsystemStatus.hostOf]: that gives the value itself if it isn't a url, credentials included. */
        private fun hostOf(url: String): String = runCatching { URI(url).host }.getOrNull() ?: "invalid url"
    }
}
