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

import jakarta.servlet.http.HttpServletRequest
import org.projectforge.web.TrustedProxies
import org.projectforge.web.WebUtils

/**
 * The networks the machine API of an app is allowed from (`projectforge.app.<id>.machine.allowedNetworks`, ip addresses
 * or networks like `10.8.0.0/16`, comma separated); nothing configured allows every address. Besides, the prefix
 * `/rsApiKey/` lets a reverse proxy restrict these calls to an internal network on its own.
 */
internal class AllowedNetworks(definition: String?) {
    private val networks = TrustedProxies(definition)

    fun allows(address: String?) = networks.isEmpty || networks.isTrusted(address)
}

/**
 * The address of the caller. `X-Forwarded-For` ("client, proxy 1, ..., proxy n") is only believed if the request came from a
 * trusted proxy, and then read from the right: the entries our own proxies appended are skipped, the first other one is the
 * caller. The first entry of the list is not used, it is what the caller itself sent (a proxy appends to it). An entry that
 * isn't an ip address is not believed, then the address of the host the request came from counts. An IPv4 address in IPv6
 * notation (`::ffff:10.8.1.2`) is the IPv4 address.
 */
internal fun clientAddress(request: HttpServletRequest): String? {
    // Every line of X-Forwarded-For (a proxy may add one of its own instead of appending), as an app reads them.
    val forwarded = request.getHeaders("X-Forwarded-For")?.toList().orEmpty()
    return clientAddress(request.remoteAddr, forwarded.takeIf { it.isNotEmpty() }?.joinToString(","), WebUtils.trustedProxies)
}

/** See [clientAddress]. */
internal fun clientAddress(remoteAddr: String?, forwardedFor: String?, trustedProxies: TrustedProxies): String? {
    val remote = remoteAddr?.let { normalizeAddress(it) } ?: return null
    if (forwardedFor == null || !trustedProxies.isTrusted(remote)) return remote
    for (entry in forwardedFor.split(',').reversed()) {
        val address = normalizeAddress(entry) ?: return remote
        if (!trustedProxies.isTrusted(address)) return address
    }
    return remote // Only proxies of ours in the list.
}

/**
 * The ip literal in its plain form, null if [value] isn't one (no host name, so that nothing is looked up). An IPv4 address
 * in IPv6 notation (`::ffff:10.8.1.2`, `::ffff:0a08:0102`) is returned as the IPv4 address.
 */
private fun normalizeAddress(value: String): String? {
    val address = value.trim().removeSurrounding("[", "]").substringBefore('%').lowercase()
    if (address.isEmpty() || address.length > 45) return null
    if (!address.contains(':')) return address.takeIf { ipv4(it) != null }
    val groups = ipv6(address) ?: return null
    if (groups.take(5).all { it == 0 } && groups[5] == 0xffff) {
        return "${groups[6] shr 8}.${groups[6] and 0xff}.${groups[7] shr 8}.${groups[7] and 0xff}"
    }
    return address
}

/** The four octets of a dotted IPv4 address, null if it isn't one. */
private fun ipv4(value: String): List<Int>? {
    val parts = value.split('.')
    if (parts.size != 4) return null
    return parts.map { part ->
        if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
        part.toInt().takeIf { it <= 255 } ?: return null
    }
}

/** The eight 16 bit groups of an IPv6 address (`::` expanded, a trailing IPv4 part counted as two groups), null if it isn't one. */
private fun ipv6(value: String): List<Int>? {
    if (value.indexOf("::") != value.lastIndexOf("::")) return null
    fun groups(text: String): List<Int>? {
        if (text.isEmpty()) return emptyList()
        val parts = text.split(':')
        val result = mutableListOf<Int>()
        for ((index, part) in parts.withIndex()) {
            if (index == parts.lastIndex && part.contains('.')) {
                val octets = ipv4(part) ?: return null
                result += (octets[0] shl 8) or octets[1]
                result += (octets[2] shl 8) or octets[3]
            } else {
                if (part.isEmpty() || part.length > 4 || !part.all { it in '0'..'9' || it in 'a'..'f' }) return null
                result += part.toInt(16)
            }
        }
        return result
    }
    val compressed = value.indexOf("::")
    if (compressed < 0) return groups(value)?.takeIf { it.size == 8 }
    val head = groups(value.substring(0, compressed)) ?: return null
    val tail = groups(value.substring(compressed + 2)) ?: return null
    if (head.size + tail.size > 7) return null
    return head + List(8 - head.size - tail.size) { 0 } + tail
}
