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

package org.projectforge.web

import io.github.oshai.kotlinlogging.KotlinLogging

private val log = KotlinLogging.logger {}

/**
 * Which hosts may tell ProjectForge the client's ip address via `X-Forwarded-For`.
 *
 * `X-Forwarded-For` is an ordinary request header, so any client can send one. Only a reverse proxy in front of
 * ProjectForge may be believed - otherwise a client picks its own ip address, which defeats everything keyed by
 * it: the brute force protection of [org.projectforge.business.login.LoginProtection] (a new fake ip per attempt
 * lifts the brake, a victim's ip blocks that victim) as well as every ip in the logs.
 *
 * Configured by `projectforge.security.trustedProxies`, see application.properties for the default.
 *
 * @see WebUtils.getClientIp
 */
class TrustedProxies(definition: String?) {
    private val ranges: IpRanges

    /**
     * True, if nothing is configured: then no `X-Forwarded-For` is used at all.
     */
    val isEmpty: Boolean
        get() = ranges.isEmpty

    init {
        val result = IpRanges.parse(definition)
        result.invalidEntries.forEach { entry ->
            log.warn { "Ignoring trusted proxy '$entry' of projectforge.security.trustedProxies: not an ip address or CIDR range (prefix length 0..32 for IPv4, 0..128 for IPv6)." }
        }
        ranges = result.ranges
    }

    /**
     * @param address The address of the host the request came from ([jakarta.servlet.ServletRequest.getRemoteAddr]).
     * @return True, if a `X-Forwarded-For` sent by this host may be believed.
     */
    fun isTrusted(address: String?): Boolean {
        return ranges.contains(address)
    }

    companion object {
        /**
         * @see IpRanges.parseAddress
         */
        internal fun parseAddress(address: String?): ByteArray? = IpRanges.parseAddress(address)
    }
}
